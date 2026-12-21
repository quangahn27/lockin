package expo.modules.lockincore

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * ĐỒNG HỒ BÁO THỨC (DESIGN 3, 5.8). File này có 3 phần:
 *  - ReminderAlarms: hẹn báo thức cho mốc nhắc kế tiếp (chỉ MỘT báo thức tại một thời điểm).
 *  - ReminderReceiver: báo thức nổ → chốt sổ → tính số phút đã học → CHỈ nhắc nếu còn thiếu → hẹn mốc kế tiếp.
 *  - BootReceiver: hẹn lại báo thức khi khởi động máy, cập nhật app, đổi giờ, đổi múi giờ.
 *
 * Vì sao cần BootReceiver: Android XÓA mọi báo thức của mọi app khi tắt máy. Đổi giờ/múi giờ thì
 * mốc đã hẹn (tính bằng mili giây) không còn đúng "20:00" nữa, nên phải tính lại.
 *
 * Quy tắc 6: mọi xử lý đều bọc try/catch, lỗi ghi vào nhật ký gác cổng (ERROR) và log tag "LockIn".
 */
internal object ReminderAlarms {

  const val ACTION_REMINDER = "expo.modules.lockincore.REMINDER"
  const val EXTRA_SLOT = "lockin.slot"
  const val EXTRA_AT = "lockin.at"
  private const val REQUEST_CODE = 2001
  private const val TAG = "LockIn"

  /**
   * Hẹn (hoặc hẹn lại) báo thức cho mốc nhắc gần nhất sau [nowMs]. Báo thức cũ (nếu có) bị thay thế.
   * Không còn giờ nhắc nào thì hủy báo thức. Trả về mốc đã hẹn.
   */
  fun reschedule(context: Context, nowMs: Long = System.currentTimeMillis()): ReminderPlanner.Slot? {
    val settings = LockinRepository.get(context).getSettings()
    val next = ReminderPlanner.nextAfter(settings.reminderTimes, nowMs, TimeZone.getDefault())
    val am = context.getSystemService(AlarmManager::class.java)
    val pi = pendingIntent(context, next)
    if (next == null) {
      am.cancel(pi)
      Log.i(TAG, "Không có giờ nhắc nào, đã hủy báo thức")
      return null
    }
    // setExactAndAllowWhileIdle: nổ ĐÚNG giờ, kể cả khi máy đang ngủ sâu (Doze).
    // Quyền USE_EXACT_ALARM được cấp sẵn khi cài (DESIGN 5.8). Nếu vì lý do nào đó không được phép
    // báo thức chính xác, dùng báo thức gần đúng (có thể trễ vài phút) còn hơn là không nhắc.
    if (canScheduleExact(am)) {
      am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.atMs, pi)
    } else {
      am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.atMs, pi)
    }
    Log.i(TAG, "Đã hẹn nhắc ${next.time} lúc ${format(next.atMs)}")
    return next
  }

  /** Được phép hẹn báo thức chính xác không (Android 12+ mới có giới hạn này). */
  fun canScheduleExact(am: AlarmManager): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()

  /**
   * Lệnh gửi tới ReminderReceiver khi báo thức nổ, kèm giờ của mốc. Luôn dùng cùng một REQUEST_CODE
   * nên hẹn lần mới sẽ THAY báo thức cũ chứ không tạo thêm.
   */
  private fun pendingIntent(context: Context, slot: ReminderPlanner.Slot?): PendingIntent {
    val intent = Intent(context, ReminderReceiver::class.java).setAction(ACTION_REMINDER)
    if (slot != null) {
      intent.putExtra(EXTRA_SLOT, slot.time)
      intent.putExtra(EXTRA_AT, slot.atMs)
    }
    return PendingIntent.getBroadcast(
      context, REQUEST_CODE, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
  }

  fun format(ms: Long): String = SimpleDateFormat("dd/MM HH:mm", Locale.US).format(Date(ms))

  /**
   * Chạy [block] ở luồng phụ cho một BroadcastReceiver. Receiver chạy trên luồng chính và chỉ có
   * vài giây; đọc Sổ và nhật ký Android có thể mất lâu hơn, nên dùng goAsync() để xin thêm thời gian
   * rồi làm ở luồng phụ. Lỗi được bắt và ghi lại, không bao giờ làm sập app.
   */
  fun runAsync(receiver: BroadcastReceiver, context: Context, what: String, block: (Context) -> Unit) {
    val app = context.applicationContext
    val pending = receiver.goAsync()
    Thread {
      try {
        block(app)
      } catch (t: Throwable) {
        Log.e(TAG, "Lỗi $what", t)
        try {
          LockinRepository.get(app).log("ERROR", null, "$what: ${t.javaClass.simpleName}: ${t.message}".take(300))
        } catch (_: Throwable) {
          // Ghi Sổ cũng lỗi thì đành chịu, chỉ còn log của Android.
        }
      } finally {
        pending.finish()
      }
    }.start()
  }
}

/** Báo thức nhắc học nổ (DESIGN 5.8). */
class ReminderReceiver : BroadcastReceiver() {

  override fun onReceive(context: Context, intent: Intent) {
    try {
      if (intent.action != ReminderAlarms.ACTION_REMINDER) return
      ReminderAlarms.runAsync(this, context, "nhắc nhở") { app ->
        try {
          handle(app, intent)
        } finally {
          // Dù kiểm tra có lỗi, vẫn hẹn mốc kế tiếp: một lần lỗi không được làm mất mọi lần nhắc sau.
          ReminderAlarms.reschedule(app)
          // Lưới an toàn (bản 8): báo thức chính xác là lúc Android cho phép bật dịch vụ nền từ nền,
          // nên nhân tiện bật lại gác cổng nếu nó đã bị dọn.
          GatekeeperService.start(app)
        }
      }
    } catch (t: Throwable) {
      Log.e("LockIn", "Lỗi khi nhận báo thức", t)
    }
  }

  private fun handle(context: Context, intent: Intent) {
    val now = System.currentTimeMillis()
    val slot = intent.getStringExtra(ReminderAlarms.EXTRA_SLOT) ?: "?"
    val scheduledAt = intent.getLongExtra(ReminderAlarms.EXTRA_AT, now)
    val repo = LockinRepository.get(context)
    // getToday: chốt sổ nếu đã qua ngày, rồi đọc nhật ký Android để có số giây học MỚI NHẤT.
    val today = repo.getToday(now)
    when (val out = ReminderPlanner.decide(slot, scheduledAt, now, today.row, TimeZone.getDefault())) {
      is ReminderPlanner.Outcome.Send -> {
        if (ReminderNotifier.canPost(context)) {
          ReminderNotifier.showReminder(context, out.title, out.text, repo.studyPackage())
          repo.log("REMINDER_SENT", null, out.detail, now)
        } else {
          // Người dùng tắt thông báo của LockIn: ghi lại để nhìn nhật ký là biết vì sao không thấy nhắc.
          repo.log("ERROR", null, "${out.detail}, nhưng thông báo của LockIn đang bị tắt", now)
        }
      }
      is ReminderPlanner.Outcome.Skip -> {
        if (out.met) ReminderNotifier.cancelReminder(context)
        repo.log("REMINDER_SKIPPED", null, out.detail, now)
      }
    }
  }
}

/**
 * Hẹn lại báo thức khi: khởi động máy xong, vừa cài bản LockIn mới, đổi giờ, đổi múi giờ (DESIGN 5.8).
 * Các sự kiện này do Android gửi; sự kiện lạ thì bỏ qua.
 *
 * Bản 9 (quyết định #34): nhận thêm tín hiệu sớm LOCKED_BOOT_COMPLETED (máy vừa hiện màn hình khóa) để
 * bật gác cổng ngay, khỏi đợi ~24 giây tới lượt BOOT_COMPLETED. Vì vậy receiver này được đánh dấu
 * directBootAware trong manifest: Android gọi nó cả khi máy chưa mở khóa, lúc đó KHÔNG được đọc Sổ.
 * Làm gì trong từng trường hợp là luật của BootPolicy (lớp thuần, có unit test).
 */
class BootReceiver : BroadcastReceiver() {

  override fun onReceive(context: Context, intent: Intent) {
    try {
      val action = intent.action ?: return
      if (action !in ACTIONS) return
      val todo = BootPolicy.onSignal(
        isLockedBoot = action == Intent.ACTION_LOCKED_BOOT_COMPLETED,
        unlocked = DirectBootState.isUnlocked(context),
        gatekeeperWanted = DirectBootState.gatekeeperWanted(context),
      )
      Log.i("LockIn", "$action → $todo")
      when (todo) {
        BootPolicy.Action.IGNORE -> Unit
        // Chưa mở khóa: chỉ bật gác cổng (chế độ đợi mở khóa), không đụng Sổ, không hẹn báo thức.
        // BOOT_COMPLETED tới sau khi mở khóa sẽ hẹn lại báo thức như thường.
        BootPolicy.Action.START_BEFORE_UNLOCK -> GatekeeperService.startBeforeUnlock(context)
        BootPolicy.Action.NORMAL -> ReminderAlarms.runAsync(this, context, "hẹn lại báo thức") { app ->
          val next = ReminderAlarms.reschedule(app)
          // Bản 8: khởi động máy xong / vừa cài bản mới thì bật gác cổng (dịch vụ nền). Gác cổng bản cũ là
          // Trợ năng nên Android tự bật; dịch vụ nền thì LockIn phải tự bật.
          GatekeeperService.start(app)
          Log.i("LockIn", "$action → hẹn nhắc kế tiếp: ${next?.let { ReminderAlarms.format(it.atMs) } ?: "không có"}")
        }
      }
    } catch (t: Throwable) {
      Log.e("LockIn", "Lỗi BootReceiver", t)
    }
  }

  private companion object {
    val ACTIONS = setOf(
      Intent.ACTION_LOCKED_BOOT_COMPLETED, // bản 9: tín hiệu sớm, tới khi máy vừa hiện màn hình khóa
      Intent.ACTION_BOOT_COMPLETED,
      Intent.ACTION_MY_PACKAGE_REPLACED,
      Intent.ACTION_TIME_CHANGED,     // "android.intent.action.TIME_SET": người dùng đổi giờ
      Intent.ACTION_TIMEZONE_CHANGED,
    )
  }
}
