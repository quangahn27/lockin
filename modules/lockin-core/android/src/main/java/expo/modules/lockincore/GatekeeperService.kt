package expo.modules.lockincore

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import java.util.TimeZone

/**
 * GatekeeperService: "Gác cổng" (DESIGN 3, 5.5).
 *
 * Đây là một AccessibilityService (dịch vụ Trợ năng). Android giữ dịch vụ này sống suốt, kể cả khi
 * LockIn bị vuốt tắt khỏi đa nhiệm, và tự bật lại sau khi khởi động máy. Mỗi khi một cửa sổ mới hiện
 * lên (người dùng chuyển app), Android báo cho dịch vụ biết TÊN GÓI của app đó. Gác cổng KHÔNG đọc
 * nội dung màn hình (canRetrieveWindowContent = false trong gatekeeper_config.xml).
 *
 * Lớp này chỉ "đi dây": quyết định nằm ở LockDecider (lớp thuần, có unit test), dữ liệu lấy qua
 * LockinRepository (thủ thư của Sổ).
 *
 * Hai điều quan trọng:
 *  1. MỌI xử lý đều bọc try/catch (quy tắc 6). Nếu dịch vụ bị crash, Android sẽ TỰ TẮT Trợ năng
 *     và người dùng phải vào Cài đặt bật lại bằng tay.
 *  2. Việc nặng (đọc Sổ, đọc nhật ký Android) chạy ở một luồng riêng ("worker"), không chạy trên
 *     luồng chính, để không bao giờ làm đơ máy.
 */
class GatekeeperService : AccessibilityService() {

  private var thread: HandlerThread? = null
  private var worker: Handler? = null

  // Các biến dưới đây CHỈ được đọc/ghi trên luồng worker (lần lượt từng việc), nên không cần khóa.

  /** App đang ở trên màn hình, theo sự kiện gần nhất (không tính lớp phủ như thanh thông báo, bàn phím). */
  private var currentPackage: String? = null

  /** Dòng nhật ký BLOCK/ALLOW gần nhất, để không ghi trùng (xem shouldLog). */
  private var lastLogged: Triple<String, String, Long>? = null

  /** Việc "kiểm tra lại" đã hẹn trước (hạn mức sắp hết, hết giờ mở khẩn cấp, sang ngày mới). */
  private val recheck = Runnable { safely("recheck") { evaluateForeground(maxAgeMs = 0) } }

  /**
   * Kiểm tra lại 2,5 giây sau mỗi lần khóa. Lý do: nhiều app (YouTube, Chrome) lúc khởi động TỰ MỞ
   * THÊM một màn hình nữa, chen lên trên màn khóa. Bình thường gác cổng nhận được sự kiện và khóa lại
   * ngay, nhưng nếu lỡ mất sự kiện đó thì lần kiểm tra này sẽ bắt được.
   */
  private val verifyAfterBlock = Runnable { safely("verify") { evaluateForeground(maxAgeMs = CACHE_MS) } }

  /**
   * Bật màn hình / mở khóa máy thì kiểm tra lại app đang mở. Lý do: lúc máy ngủ, đồng hồ hẹn giờ
   * của luồng worker cũng ngủ theo, nên việc kiểm tra đã hẹn có thể bị trễ.
   * Ví dụ: tối qua tắt màn hình khi đang ở YouTube (đã đủ KPI), sáng nay bật lên là ngày mới → phải khóa.
   */
  private val screenReceiver = object : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
      post("screen") { evaluateForeground(maxAgeMs = 0) }
    }
  }

  private fun repo() = LockinRepository.get(this)

  // ===================== Vòng đời dịch vụ =====================

  /** Android vừa bật gác cổng (người dùng bật Trợ năng, hoặc máy vừa khởi động xong). */
  override fun onServiceConnected() {
    try {
      val t = HandlerThread("lockin-gatekeeper").apply { start() }
      thread = t
      worker = Handler(t.looper)
      val filter = IntentFilter().apply {
        addAction(Intent.ACTION_SCREEN_ON)
        addAction(Intent.ACTION_USER_PRESENT)
      }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
      } else {
        registerReceiver(screenReceiver, filter)
      }
      Log.i(TAG, "Gác cổng đã bật")
      lastEventAtMs = System.currentTimeMillis()
      post("start") {
        repo().log("SERVICE_START", null, "Gác cổng đã bật")
        // Vừa bật (sau khởi động máy, hoặc sau khi bị hệ thống tắt rồi bật lại) thì có thể đang có
        // sẵn một app bị giới hạn trên màn hình mà gác cổng chưa hề nhận được sự kiện nào của nó.
        evaluateForeground(maxAgeMs = 0)
      }
    } catch (t: Throwable) {
      Log.e(TAG, "Lỗi khi bật gác cổng", t)
    }
  }

  /**
   * Android báo có cửa sổ mới hiện lên. Hàm này chạy trên luồng CHÍNH nên chỉ lấy tên gói rồi
   * chuyển việc sang luồng worker ngay.
   */
  override fun onAccessibilityEvent(event: AccessibilityEvent?) {
    try {
      if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
      lastEventAtMs = System.currentTimeMillis()
      val pkg = event.packageName?.toString() ?: return
      post("event") { onWindow(pkg) }
    } catch (t: Throwable) {
      Log.e(TAG, "Lỗi khi nhận sự kiện", t)
    }
  }

  /** Bắt buộc phải có. Gác cổng không đọc to hay rung gì nên không cần làm gì. */
  override fun onInterrupt() = Unit

  /** Android tắt gác cổng (người dùng tắt Trợ năng, hoặc hệ thống tắt). */
  override fun onDestroy() {
    try {
      unregisterReceiver(screenReceiver)
    } catch (t: Throwable) {
      Log.w(TAG, "Bỏ đăng ký receiver thất bại", t)
    }
    try {
      Log.i(TAG, "Gác cổng đã tắt")
      repo().log("SERVICE_STOP", null, "Gác cổng đã tắt")
    } catch (t: Throwable) {
      Log.e(TAG, "Lỗi khi ghi SERVICE_STOP", t)
    }
    worker?.removeCallbacksAndMessages(null) // hủy mọi việc đã hẹn (recheck, verifyAfterBlock)
    thread?.quitSafely()
    worker = null
    thread = null
    super.onDestroy()
  }

  // ===================== Xử lý trên luồng worker =====================

  /** Một cửa sổ mới vừa hiện lên (DESIGN 5.5). */
  private fun onWindow(pkg: String) {
    val system = SystemPackages.get(this).get()
    // Lớp phủ (thanh thông báo, bàn phím, hộp thoại xin quyền...): không phải chuyển app, nhưng có thể
    // đã kéo một app bị giới hạn lên trên màn khóa (ví dụ YouTube bật hộp thoại xin quyền). Vì vậy
    // hỏi Nhật ký Android xem BÊN DƯỚI lớp phủ là app nào rồi kiểm tra app đó.
    if (pkg in system.overlayPackages) {
      evaluateForeground(maxAgeMs = CACHE_MS)
      return
    }
    setCurrent(pkg)?.let { changed -> evaluate(pkg, maxAgeMs = CACHE_MS, foregroundChanged = changed) }
  }

  /**
   * Hỏi Nhật ký Android xem app nào đang thật sự ở trên màn hình (bỏ qua lớp phủ), rồi kiểm tra app đó.
   * Dùng khi: gác cổng vừa bật, gặp lớp phủ, đến giờ đã hẹn, bật màn hình, và sau mỗi lần khóa.
   * Nhật ký Android không trả lời được (chưa có quyền...) thì dùng app gác cổng thấy gần nhất.
   */
  private fun evaluateForeground(maxAgeMs: Long) {
    val system = SystemPackages.get(this).get()
    val pkg = foregroundFromUsageLog(system.overlayPackages) ?: currentPackage ?: return
    setCurrent(pkg)?.let { changed -> evaluate(pkg, maxAgeMs, foregroundChanged = changed) }
  }

  /**
   * Ghi nhận [pkg] là app đang ở trên màn hình. Trả về null nếu app này được bảo vệ (LockIn, launcher,
   * System UI, Cài đặt: DESIGN 5.5 bước 1, bỏ qua), ngược lại trả về "có phải vừa chuyển sang app này không".
   */
  private fun setCurrent(pkg: String): Boolean? {
    val changed = pkg != currentPackage
    currentPackage = pkg
    // Đã chuyển sang app khác thì việc hẹn kiểm tra lại của app cũ không còn ý nghĩa.
    if (changed) worker?.removeCallbacks(recheck)
    return if (pkg in SystemPackages.get(this).get().protectedPackages) null else changed
  }

  private fun foregroundFromUsageLog(overlays: Set<String>): String? {
    val reader = UsageReader(this)
    if (!reader.hasUsageAccess()) return null
    val now = System.currentTimeMillis()
    val events = reader.readEvents(now - FOREGROUND_LOOKBACK_MS, now) ?: return null
    return UsageCalculator.foregroundPackage(events.list, overlays)
  }

  private fun evaluate(pkg: String, maxAgeMs: Long, foregroundChanged: Boolean) {
    val now = System.currentTimeMillis()
    val check = repo().checkGate(pkg, now, maxAgeMs)
    val decision = check.decision
    if (decision.reason == LockDecider.Reason.NOT_RESTRICTED) return // app thường: không làm gì, không ghi log

    when (decision) {
      is LockDecider.Decision.Block -> {
        worker?.removeCallbacks(recheck)
        // Luôn mở màn khóa, kể cả khi vừa mở cách đây 1 giây: nếu bỏ qua thì người dùng bấm Home
        // rồi mở lại YouTube thật nhanh là lọt.
        startActivity(LockActivity.intentFor(this, check))
        worker?.removeCallbacks(verifyAfterBlock)
        worker?.postDelayed(verifyAfterBlock, VERIFY_DELAY_MS)
      }
      is LockDecider.Decision.Allow -> {
        val at = decision.recheckAtMs
        worker?.removeCallbacks(recheck)
        // +1 giây cho chắc: kiểm tra lúc hạn mức VỪA hết, không phải trước đó một chút.
        if (at != null) worker?.postDelayed(recheck, (at - now).coerceAtLeast(0) + 1_000)
      }
    }

    val type = if (decision is LockDecider.Decision.Block) "BLOCK" else "ALLOW"
    val detail = LockDecider.describe(decision, check.input, TimeZone.getDefault())
    if (shouldLog(pkg, type + decision.reason, now, foregroundChanged)) {
      repo().log(type, pkg, detail, now)
      lastLogged = Triple(pkg, type + decision.reason, now)
    }
    Log.d(TAG, "$type $pkg: $detail")
  }

  /**
   * Chống ghi trùng nhật ký. Một app như YouTube có thể báo "cửa sổ mới" nhiều lần liên tiếp
   * (mở video, mở hộp thoại...). Chỉ ghi khi:
   *  - quyết định KHÁC lần ghi trước (ví dụ ALLOW → BLOCK khi hết hạn mức), hoặc
   *  - người dùng vừa mở lại app (từ app khác chuyển sang) và đã quá 2 giây kể từ lần ghi giống hệt.
   */
  private fun shouldLog(pkg: String, key: String, now: Long, foregroundChanged: Boolean): Boolean {
    val last = lastLogged ?: return true
    if (last.first != pkg || last.second != key) return true
    return foregroundChanged && now - last.third >= DUPLICATE_MS
  }

  /** Chuyển việc sang luồng worker, bọc try/catch. Lỗi được ghi vào nhật ký gác cổng (loại ERROR). */
  private fun post(what: String, block: () -> Unit) {
    worker?.post { safely(what, block) }
  }

  private fun safely(what: String, block: () -> Unit) {
    try {
      block()
    } catch (t: Throwable) {
      Log.e(TAG, "Lỗi gác cổng ($what)", t)
      try {
        repo().log("ERROR", currentPackage, "$what: ${t.javaClass.simpleName}: ${t.message}".take(300))
      } catch (_: Throwable) {
        // Ghi Sổ cũng lỗi thì đành chịu, chỉ còn log của Android.
      }
    }
  }

  companion object {
    private const val TAG = "LockIn"
    /** Dùng lại số liệu đã đọc trong vòng 10 giây (DESIGN 5.5). */
    private const val CACHE_MS = 10_000L
    private const val DUPLICATE_MS = 2_000L
    private const val VERIFY_DELAY_MS = 2_500L
    /** Đọc Nhật ký Android 30 phút gần nhất (cộng thêm 2 giờ đọc dư sẵn có) để tìm app trên màn hình. */
    private const val FOREGROUND_LOOKBACK_MS = 30 * 60_000L

    /**
     * Lần gần nhất gác cổng nhận được sự kiện từ Android (mili giây), để màn Nhật ký gác cổng hiện
     * "hoạt động gần nhất" (DESIGN 5.10). Chỉ giữ trong bộ nhớ: gác cổng và giao diện LockIn chạy chung
     * một tiến trình nên đọc được trực tiếp. Tiến trình vừa khởi động lại thì là null.
     */
    @Volatile var lastEventAtMs: Long? = null
      private set

    /**
     * Gác cổng có đang được bật trong Cài đặt Trợ năng không (DESIGN 5.10).
     * Đọc danh sách dịch vụ Trợ năng đang bật của hệ thống, tìm tên GatekeeperService trong đó.
     */
    fun isEnabled(context: Context): Boolean {
      val cr = context.contentResolver
      if (Settings.Secure.getInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 0) != 1) return false
      val list = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
      val me = ComponentName(context, GatekeeperService::class.java)
      return list.split(':').any { ComponentName.unflattenFromString(it) == me }
    }
  }
}
