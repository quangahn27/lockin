package expo.modules.lockincore

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import java.util.TimeZone

/**
 * GatekeeperService: "Gác cổng" (DESIGN 3, 5.5).
 *
 * BẢN 8 (quyết định #33): gác cổng KHÔNG còn là dịch vụ Trợ năng. Lý do: app ngân hàng và app nhà nước
 * (TPBank, VNeID...) từ chối chạy khi có app ngoài đang bật Trợ năng. Thay vào đó:
 *
 *  - Đây là một "dịch vụ nền có thông báo cố định" (Foreground Service). Android giữ dịch vụ loại này
 *    sống kể cả khi LockIn bị vuốt khỏi đa nhiệm, đổi lại phải luôn có một thông báo "LockIn đang bảo vệ".
 *  - Không còn ai BÁO cho gác cổng khi người dùng chuyển app, nên gác cổng tự HỎI: cứ 0,4 giây đọc phần
 *    mới của Nhật ký Android để biết app nào vừa lên màn hình (UsageCalculator.advanceForeground).
 *  - Chỉ hỏi khi cần (LockDecider.watchPlan): màn hình đang bật, đã qua giờ bắt đầu khóa, và còn app có thể
 *    bị khóa. Không có app Giới hạn nào thì dịch vụ tự tắt luôn (thông báo cũng biến mất).
 *  - Màn khóa vẫn là LockActivity. Muốn mở màn hình từ nền, Android yêu cầu quyền
 *    "Hiển thị trên ứng dụng khác" (SYSTEM_ALERT_WINDOW).
 *
 * Lớp này chỉ "đi dây": quyết định nằm ở LockDecider (lớp thuần, có unit test), dữ liệu lấy qua
 * LockinRepository (thủ thư của Sổ).
 *
 * Bản 9 (quyết định #34): gác cổng được bật NGAY khi máy vừa khởi động, lúc còn ở màn hình khóa (tín hiệu
 * LOCKED_BOOT_COMPLETED, xem BootPolicy), thay vì đợi ~24 giây tới lượt BOOT_COMPLETED. Lúc đó Android
 * còn khóa Sổ và Nhật ký Android, nên gác cổng chỉ hiện thông báo rồi ĐỢI người dùng mở khóa máy (xem
 * waitForUnlock). Mở khóa xong mới bắt đầu làm việc (beginWork). Vì vậy trong manifest dịch vụ này được
 * đánh dấu directBootAware.
 *
 * Như bản cũ: MỌI xử lý đều bọc try/catch (quy tắc 6), và việc nặng (đọc Sổ, đọc nhật ký Android) chạy
 * ở một luồng riêng ("worker") để không bao giờ làm đơ máy.
 */
class GatekeeperService : Service() {

  private var thread: HandlerThread? = null
  private var worker: Handler? = null

  // Các biến dưới đây CHỈ được đọc/ghi trên luồng worker (lần lượt từng việc), nên không cần khóa.

  /** App đang ở trên màn hình theo Nhật ký Android (không tính lớp phủ như thanh thông báo, bàn phím). */
  private var currentPackage: String? = null

  /** Đã đọc Nhật ký Android tới thời điểm này (mili giây). 0 = chưa đọc lần nào. */
  private var readUntilMs = 0L

  /** Đang theo dõi app đang mở (LockDecider.watchPlan trả lời "Now"). */
  private var watching = false

  /** Màn hình đang bật. Tắt màn hình thì ngừng đọc nhật ký cho đỡ tốn pin. */
  private var interactive = true

  /** Lúc cần kiểm tra lại app đang mở dù không chuyển app (hạn mức sắp hết, hết giờ mở khẩn cấp...). */
  private var recheckAtMs: Long? = null

  /** Dòng nhật ký BLOCK/ALLOW gần nhất, để không ghi trùng (xem shouldLog). */
  private var lastLogged: Triple<String, String, Long>? = null

  /** Đã ghi lỗi "thiếu quyền Hiển thị trên ứng dụng khác" cho lần mở app này chưa (không ghi lặp mỗi 2,5 giây). */
  private var overlayErrorLogged = false

  /** Gác cổng tự tắt có chủ ý (không có app Giới hạn), để ghi nhật ký cho đúng. */
  @Volatile private var stoppingOnPurpose = false

  /** Lần "start" gần nhất, để chỉ tự tắt khi không có lệnh bật mới hơn (xem stopOnPurpose). */
  @Volatile private var lastStartId = 0

  private val usage by lazy { UsageReader(this) }

  /** Luồng chính, để xử lý việc mở khóa máy (đăng ký receiver phải làm ở đây). */
  private val main = Handler(Looper.getMainLooper())

  /**
   * Đã bắt đầu làm việc chưa (beginWork). Chưa = máy vừa khởi động, chưa mở khóa: chưa được đọc Sổ.
   * Ghi ở luồng chính, đọc ở luồng worker → @Volatile.
   */
  @Volatile private var begun = false

  /** Đã đăng ký nghe bật/tắt màn hình (chỉ sau beginWork). */
  private var screenReceiverRegistered = false

  /** Đang nghe "người dùng vừa mở khóa máy" (chỉ khi bật lúc máy chưa mở khóa). */
  private var unlockReceiverRegistered = false

  /**
   * Trong 60 giây đầu sau khi bắt đầu làm việc, mỗi nhịp đọc chồng lên 60 giây trước (thay vì 3 giây).
   * Lý do: ngay sau khi mở khóa máy, Android có thể ghi các lần mở app hơi trễ (đang nạp Nhật ký). Đọc
   * chồng dài hơn thì không lỡ dòng "TikTok vừa mở" được ghi muộn. Chỉ 60 giây, nên không tốn pin.
   * Chỉ đọc/ghi trên luồng worker.
   */
  private var earlyUntilMs = 0L

  /** Một nhịp đọc Nhật ký Android (mỗi 0,4 giây khi đang theo dõi). */
  private val tick = Runnable { safely("tick") { onTick() } }

  /** Tính lại "có cần theo dõi không" (mỗi 30 giây khi đang theo dõi, hoặc đúng lúc hết giờ ngủ). */
  private val replanTask = Runnable { safely("replan") { replan(resync = true) } }

  /**
   * Bật/tắt màn hình. Tắt: ngừng đọc. Bật / mở khóa máy: xem lại app đang mở ngay, vì lúc máy ngủ đồng hồ
   * hẹn giờ của luồng worker cũng ngủ theo. Ví dụ tối qua tắt màn hình khi đang ở YouTube (đã đủ KPI),
   * sáng nay qua 09:00 bật lên là ngày mới → phải khóa.
   */
  private val screenReceiver = object : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
      val on = intent.action != Intent.ACTION_SCREEN_OFF
      post("screen") {
        interactive = on
        if (on) {
          replan(resync = true)
        } else {
          worker?.removeCallbacks(tick)
        }
      }
    }
  }

  private fun repo() = LockinRepository.get(this)

  // ===================== Vòng đời dịch vụ =====================

  override fun onCreate() {
    super.onCreate()
    try {
      // Phải hiện thông báo NGAY (Android cho vài giây), nếu không Android coi là lỗi và dừng app.
      startInForeground()
      val t = HandlerThread("lockin-gatekeeper").apply { start() }
      thread = t
      worker = Handler(t.looper)
      running = true
      if (DirectBootState.isUnlocked(this)) beginWork() else waitForUnlock()
    } catch (t: Throwable) {
      Log.e(TAG, "Lỗi khi bật gác cổng", t)
    }
  }

  /**
   * Máy vừa khởi động, người dùng chưa nhập mã PIN (bản 9). Chưa đọc được Sổ nên chưa làm gì, chỉ đợi:
   *  - nghe tín hiệu "vừa mở khóa máy" (USER_UNLOCKED) của Android;
   *  - phòng khi tín hiệu tới trễ hoặc không tới: cứ 1 giây tự hỏi lại một lần.
   * Thông báo "LockIn đang bảo vệ" đã hiện từ onCreate, nên Android giữ dịch vụ sống trong lúc đợi.
   */
  private fun waitForUnlock() {
    Log.i(TAG, "Gác cổng đã bật, đợi mở khóa máy")
    val filter = IntentFilter(Intent.ACTION_USER_UNLOCKED)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      registerReceiver(unlockReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
    } else {
      registerReceiver(unlockReceiver, filter)
    }
    unlockReceiverRegistered = true
    main.postDelayed(unlockPoll, UNLOCK_POLL_MS)
  }

  private val unlockReceiver = object : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = onUnlocked()
  }

  private val unlockPoll = object : Runnable {
    override fun run() {
      if (DirectBootState.isUnlocked(this@GatekeeperService)) onUnlocked() else main.postDelayed(this, UNLOCK_POLL_MS)
    }
  }

  /** Người dùng vừa mở khóa máy (chạy ở luồng chính; gọi nhiều lần cũng chỉ làm một lần). */
  private fun onUnlocked() {
    try {
      if (begun || !running) return
      main.removeCallbacks(unlockPoll)
      if (unlockReceiverRegistered) {
        unregisterReceiver(unlockReceiver)
        unlockReceiverRegistered = false
      }
      beginWork()
    } catch (t: Throwable) {
      Log.e(TAG, "Lỗi khi bắt đầu gác cổng sau mở khóa", t)
    }
  }

  /** Bắt đầu làm việc: nghe bật/tắt màn hình, ghi SERVICE_START, xem ngay app đang mở. Cần Sổ. */
  private fun beginWork() {
    if (begun) return
    begun = true
    val filter = IntentFilter().apply {
      addAction(Intent.ACTION_SCREEN_ON)
      addAction(Intent.ACTION_SCREEN_OFF)
      addAction(Intent.ACTION_USER_PRESENT)
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
    } else {
      registerReceiver(screenReceiver, filter)
    }
    screenReceiverRegistered = true
    lastEventAtMs = System.currentTimeMillis()
    Log.i(TAG, "Gác cổng bắt đầu làm việc")
    post("start") {
      interactive = getSystemService(PowerManager::class.java).isInteractive
      earlyUntilMs = System.currentTimeMillis() + EARLY_PHASE_MS
      repo().log("SERVICE_START", null, "Gác cổng đã bật")
      // Vừa bật (sau khởi động máy, sau khi bị Android dọn rồi tự bật lại...) thì có thể đang có sẵn
      // một app bị giới hạn trên màn hình: replan(resync = true) sẽ xem app đó ngay.
      replan(resync = true)
    }
  }

  /**
   * LockIn gọi start() (mở app, lưu quy tắc, khởi động máy, báo thức...). Mỗi lần như vậy Android bắt
   * phải gọi lại startForeground, rồi gác cổng tính lại xem có cần theo dõi không (quy tắc có thể vừa đổi).
   * START_STICKY: nếu Android dọn tiến trình vì thiếu RAM, Android sẽ tự bật lại dịch vụ khi có thể.
   */
  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    lastStartId = startId
    stoppingOnPurpose = false
    try {
      startInForeground()
    } catch (t: Throwable) {
      Log.e(TAG, "Lỗi khi hiện thông báo gác cổng", t)
    }
    // Chưa mở khóa máy thì chưa tính được (cần Sổ): beginWork sẽ tính khi mở khóa.
    post("refresh") { if (begun) replan(resync = false) }
    return START_STICKY
  }

  /** Không cho app nào "kết nối" vào gác cổng. */
  override fun onBind(intent: Intent?): IBinder? = null

  override fun onDestroy() {
    running = false
    main.removeCallbacks(unlockPoll)
    try {
      if (screenReceiverRegistered) unregisterReceiver(screenReceiver)
      if (unlockReceiverRegistered) unregisterReceiver(unlockReceiver)
    } catch (t: Throwable) {
      Log.w(TAG, "Bỏ đăng ký receiver thất bại", t)
    }
    screenReceiverRegistered = false
    unlockReceiverRegistered = false
    // Chưa mở khóa máy thì chưa ghi được Sổ (và cũng chưa ghi SERVICE_START), nên chỉ ghi khi đã làm việc.
    if (begun) try {
      val detail = if (stoppingOnPurpose) "Gác cổng nghỉ: chưa có app bị giới hạn" else "Gác cổng đã tắt"
      Log.i(TAG, detail)
      repo().log("SERVICE_STOP", null, detail)
    } catch (t: Throwable) {
      Log.e(TAG, "Lỗi khi ghi SERVICE_STOP", t)
    }
    worker?.removeCallbacksAndMessages(null) // hủy mọi việc đã hẹn
    thread?.quitSafely()
    worker = null
    thread = null
    super.onDestroy()
  }

  // ===================== Xử lý trên luồng worker =====================

  /**
   * Tính lại "có cần theo dõi không" (LockDecider.watchPlan) rồi làm theo.
   * [resync]: đọc lại Nhật ký Android 30 phút gần nhất để biết chắc app nào đang mở, rồi kiểm tra app đó.
   */
  private fun replan(resync: Boolean) {
    val w = worker ?: return
    val now = System.currentTimeMillis()
    w.removeCallbacks(replanTask)
    val plan = repo().watchPlan(now, CACHE_MS)
    // Bản 9: nhớ "gác cổng có việc không" ở vùng đọc được khi máy còn khóa, để lần khởi động sau biết có
    // cần bật gác cổng từ màn hình khóa không (BootPolicy).
    DirectBootState.setGatekeeperWanted(this, plan != LockDecider.Watch.Never)
    Log.d(TAG, "Kế hoạch theo dõi: $plan") // chỉ hiện trong logcat (máy ảo), không ghi vào nhật ký gác cổng
    when (plan) {
      LockDecider.Watch.Never -> {
        watching = false
        w.removeCallbacks(tick)
        stopOnPurpose()
      }
      is LockDecider.Watch.At -> {
        // Chưa cần theo dõi (trước giờ bắt đầu khóa, hoặc đã đủ mục tiêu): ngủ tới mốc đó.
        watching = false
        recheckAtMs = null
        w.removeCallbacks(tick)
        w.postDelayed(replanTask, (plan.atMs - now).coerceAtLeast(0) + 1_000)
      }
      LockDecider.Watch.Now -> {
        val wasWatching = watching
        watching = true
        w.postDelayed(replanTask, REPLAN_MS)
        if (!interactive) return
        if (resync || !wasWatching) resyncForeground()
        w.removeCallbacks(tick)
        w.postDelayed(tick, POLL_MS)
      }
    }
  }

  /** Một nhịp: đọc phần mới của Nhật ký Android, thấy chuyển app thì kiểm tra app mới. */
  private fun onTick() {
    val w = worker ?: return
    if (!watching || !interactive) return
    val now = System.currentTimeMillis()
    lastEventAtMs = now
    if (now - readUntilMs > MAX_GAP_MS) {
      // Lâu rồi chưa đọc (mới bắt đầu, hoặc máy vừa ngủ làm trễ nhịp): đọc lại cho chắc thay vì đọc nối.
      resyncForeground()
    } else {
      // Đọc chồng lên 3 giây trước: phòng một sự kiện được Android ghi hơi trễ. Đọc lại không sao (xem
      // UsageCalculator.advanceForeground).
      val overlap = if (now < earlyUntilMs) EARLY_OVERLAP_MS else OVERLAP_MS
      val events = usage.readEvents(readUntilMs - overlap, now, lookbackMs = 0)
      if (events != null) {
        readUntilMs = now
        val system = SystemPackages.get(this).get()
        val pkg = UsageCalculator.advanceForeground(currentPackage, events.list, system.overlayPackages)
        if (pkg != currentPackage) {
          switchTo(pkg, maxAgeMs = CACHE_MS)
        } else {
          val due = recheckAtMs
          if (pkg != null && due != null && now >= due && pkg !in system.protectedPackages) {
            recheckAtMs = null
            evaluate(pkg, maxAgeMs = 0, foregroundChanged = false)
          }
        }
      }
    }
    w.postDelayed(tick, POLL_MS)
  }

  /**
   * Hỏi Nhật ký Android 30 phút gần nhất xem app nào đang thật sự ở trên màn hình, rồi kiểm tra app đó
   * (kể cả khi không đổi). Dùng khi: bắt đầu theo dõi, bật màn hình, tới giờ đã hẹn.
   */
  private fun resyncForeground() {
    val now = System.currentTimeMillis()
    val system = SystemPackages.get(this).get()
    val events = if (usage.hasUsageAccess()) usage.readEvents(now - FOREGROUND_LOOKBACK_MS, now) else null
    readUntilMs = now
    val pkg = events?.let { UsageCalculator.foregroundPackage(it.list, system.overlayPackages) } ?: currentPackage
    val changed = pkg != currentPackage
    currentPackage = pkg
    if (changed) {
      recheckAtMs = null
      overlayErrorLogged = false
    }
    if (pkg != null && pkg !in system.protectedPackages) evaluate(pkg, maxAgeMs = 0, foregroundChanged = changed)
  }

  /**
   * Người dùng vừa chuyển sang app [pkg]. App được bảo vệ (LockIn, launcher, System UI, Cài đặt: DESIGN 5.5
   * bước 1) thì chỉ ghi nhận, không kiểm tra.
   */
  private fun switchTo(pkg: String?, maxAgeMs: Long) {
    currentPackage = pkg
    recheckAtMs = null // việc hẹn kiểm tra lại của app cũ không còn ý nghĩa
    overlayErrorLogged = false
    if (pkg == null || pkg in SystemPackages.get(this).get().protectedPackages) return
    evaluate(pkg, maxAgeMs, foregroundChanged = true)
  }

  private fun evaluate(pkg: String, maxAgeMs: Long, foregroundChanged: Boolean) {
    val now = System.currentTimeMillis()
    val check = repo().checkGate(pkg, now, maxAgeMs)
    val decision = check.decision
    if (decision.reason == LockDecider.Reason.NOT_RESTRICTED) return // app thường: không làm gì, không ghi log

    when (decision) {
      is LockDecider.Decision.Block -> {
        // Luôn mở màn khóa, kể cả khi vừa mở cách đây 1 giây: nếu bỏ qua thì người dùng bấm Home
        // rồi mở lại YouTube thật nhanh là lọt.
        openLockScreen(check)
        // Kiểm tra lại sau 2,5 giây: nếu màn khóa đã hiện thì lúc đó app trên màn hình là LockIn và việc
        // này tự bị hủy. Nếu vẫn còn ở app bị chặn (Android chặn mở màn khóa, hoặc app tự mở lại màn của
        // nó đè lên) thì khóa lần nữa.
        recheckAtMs = now + VERIFY_DELAY_MS
      }
      is LockDecider.Decision.Allow -> {
        // +1 giây cho chắc: kiểm tra lúc hạn mức VỪA hết, không phải trước đó một chút.
        recheckAtMs = decision.recheckAtMs?.plus(1_000)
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
   * Mở màn khóa. Từ Android 10, app đang chạy nền chỉ được mở màn hình nếu người dùng đã cho phép
   * "Hiển thị trên ứng dụng khác". Thiếu quyền thì vẫn thử (một số máy vẫn cho), và ghi ERROR một lần
   * để nhìn nhật ký là biết vì sao không thấy màn khóa.
   */
  private fun openLockScreen(check: LockinRepository.GateCheck) {
    if (!Settings.canDrawOverlays(this) && !overlayErrorLogged) {
      overlayErrorLogged = true
      repo().log(
        "ERROR", check.packageName,
        "Thiếu quyền \"Hiển thị trên ứng dụng khác\": Android có thể chặn mở màn khóa",
      )
    }
    startActivity(LockActivity.intentFor(this, check))
  }

  /**
   * Chống ghi trùng nhật ký. Chỉ ghi khi:
   *  - quyết định KHÁC lần ghi trước (ví dụ ALLOW → BLOCK khi hết hạn mức), hoặc
   *  - người dùng vừa mở lại app (từ app khác chuyển sang) và đã quá 2 giây kể từ lần ghi giống hệt.
   */
  private fun shouldLog(pkg: String, key: String, now: Long, foregroundChanged: Boolean): Boolean {
    val last = lastLogged ?: return true
    if (last.first != pkg || last.second != key) return true
    return foregroundChanged && now - last.third >= DUPLICATE_MS
  }

  /**
   * Không có app Giới hạn nào: tự tắt (thông báo cố định biến mất theo). Chỉ tắt nếu không có lệnh bật
   * nào mới hơn: lỡ người dùng vừa thêm app Giới hạn thì lệnh bật mới sẽ giữ dịch vụ chạy tiếp.
   */
  private fun stopOnPurpose() {
    stoppingOnPurpose = true
    if (!stopSelfResult(lastStartId)) stoppingOnPurpose = false
  }

  // ===================== Thông báo cố định =====================

  /** Hiện thông báo "LockIn đang bảo vệ" và báo Android đây là dịch vụ nền có thông báo. */
  private fun startInForeground() {
    val nm = getSystemService(NotificationManager::class.java)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(CHANNEL_ID) == null) {
      // Mức thấp nhất: không kêu, không rung, không hiện icon trên thanh trạng thái, chỉ nằm cuối danh sách.
      val channel = NotificationChannel(CHANNEL_ID, "Gác cổng", NotificationManager.IMPORTANCE_MIN).apply {
        description = "Thông báo cố định để Android giữ gác cổng chạy. Có thể thu gọn, không tắt được gác cổng."
        setShowBadge(false)
      }
      nm.createNotificationChannel(channel)
    }
    val launch = packageManager.getLaunchIntentForPackage(packageName) ?: Intent()
    val open = PendingIntent.getActivity(
      this, 0, launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      Notification.Builder(this, CHANNEL_ID)
    } else {
      @Suppress("DEPRECATION")
      Notification.Builder(this).setPriority(Notification.PRIORITY_MIN)
    }
    val notification = builder
      .setSmallIcon(R.drawable.lockin_ic_notification)
      .setColor(ORANGE)
      .setContentTitle("LockIn đang bảo vệ")
      .setContentText("Khóa app bị giới hạn khi chưa học đủ mục tiêu.")
      .setCategory(Notification.CATEGORY_SERVICE)
      .setOngoing(true)
      .setShowWhen(false)
      .setContentIntent(open)
      .build()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
    } else {
      startForeground(NOTIFICATION_ID, notification)
    }
  }

  // ===================== Hàm phụ =====================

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
      // Lỗi giữa một nhịp thì nhịp sau không được hẹn: hẹn lại để gác cổng không "chết lặng".
      if (what == "tick" && watching && interactive) worker?.postDelayed(tick, POLL_MS)
    }
  }

  companion object {
    private const val TAG = "LockIn"
    private const val CHANNEL_ID = "lockin_gatekeeper"
    private const val NOTIFICATION_ID = 2001
    private const val ORANGE = 0xFFFF8A00.toInt()

    /** Dùng lại số liệu đã đọc trong vòng 10 giây (DESIGN 5.5). */
    private const val CACHE_MS = 10_000L
    private const val DUPLICATE_MS = 2_000L
    private const val VERIFY_DELAY_MS = 2_500L
    /** Khoảng cách giữa hai lần đọc Nhật ký Android khi đang theo dõi. */
    private const val POLL_MS = 400L
    /** Mỗi lần đọc, đọc chồng lên đoạn trước bấy nhiêu, phòng sự kiện được ghi trễ. */
    private const val OVERLAP_MS = 3_000L
    /** 60 giây đầu sau khi bắt đầu làm việc: đọc chồng dài hơn (xem earlyUntilMs). */
    private const val EARLY_PHASE_MS = 60_000L
    private const val EARLY_OVERLAP_MS = 60_000L
    /** Lúc đợi mở khóa máy: cứ bấy nhiêu tự hỏi lại một lần, phòng tín hiệu USER_UNLOCKED tới trễ. */
    private const val UNLOCK_POLL_MS = 1_000L
    /** Quá lâu không đọc thì đọc lại từ đầu thay vì đọc nối. */
    private const val MAX_GAP_MS = 10_000L
    /** Khi đang theo dõi, cứ 30 giây tính lại xem còn cần theo dõi không (ví dụ vừa học đủ). */
    private const val REPLAN_MS = 30_000L
    /** Đọc Nhật ký Android 30 phút gần nhất (cộng thêm 2 giờ đọc dư sẵn có) để tìm app trên màn hình. */
    private const val FOREGROUND_LOOKBACK_MS = 30 * 60_000L

    /**
     * Lần gần nhất gác cổng đọc Nhật ký Android (mili giây), để màn Nhật ký gác cổng hiện "hoạt động
     * gần nhất" (DESIGN 5.10). Chỉ giữ trong bộ nhớ: gác cổng và giao diện chạy chung một tiến trình.
     */
    @Volatile var lastEventAtMs: Long? = null
      private set

    /** Dịch vụ gác cổng đang chạy trong tiến trình này. */
    @Volatile var running: Boolean = false
      private set

    /**
     * Bật gác cổng (hoặc báo nó tính lại nếu đang chạy). Gọi khi: mở LockIn, lưu quy tắc / cài đặt,
     * nhập sao lưu, khởi động máy, cài bản mới, báo thức nhắc học.
     * Không có app Giới hạn mà gác cổng đang tắt thì thôi, khỏi bật lên rồi lại tắt (thông báo nháy).
     * Android có thể từ chối bật dịch vụ nền khi LockIn đang ở nền: khi đó chỉ ghi log, lần sau bật lại.
     */
    fun start(context: Context) {
      try {
        val wanted = LockinRepository.get(context).hasRestricted()
        DirectBootState.setGatekeeperWanted(context, wanted) // bản 9: cho lần khởi động sau (BootPolicy)
        if (!running && !wanted) return
        val intent = Intent(context, GatekeeperService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
          context.startForegroundService(intent)
        } else {
          context.startService(intent)
        }
      } catch (t: Throwable) {
        Log.w(TAG, "Chưa bật được gác cổng lúc này", t)
      }
    }

    /**
     * Bản 9: bật gác cổng lúc máy vừa khởi động, CHƯA mở khóa (BootReceiver nhận LOCKED_BOOT_COMPLETED).
     * Không đọc Sổ (chưa đọc được); BootPolicy đã xem cờ "gác cổng có việc" thay cho Sổ. Android cho bật
     * dịch vụ nền từ tín hiệu khởi động máy.
     */
    fun startBeforeUnlock(context: Context) {
      try {
        val intent = Intent(context, GatekeeperService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
          context.startForegroundService(intent)
        } else {
          context.startService(intent)
        }
      } catch (t: Throwable) {
        Log.w(TAG, "Chưa bật được gác cổng lúc máy còn khóa", t)
      }
    }
  }
}
