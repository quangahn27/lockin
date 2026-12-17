package expo.modules.lockincore

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build

/**
 * ReminderNotifier: gửi thông báo "Còn thiếu N phút học" (DESIGN 5.8). Chỉ lo phần HIỂN THỊ;
 * quyết định có gửi hay không nằm ở ReminderPlanner.
 *
 * Kênh thông báo (từ Android 8): người dùng chỉnh chuông/rung của từng "kênh" trong Cài đặt hệ thống.
 * App chỉ tạo kênh một lần; sau đó Android KHÔNG cho app đổi âm thanh của kênh nữa, nên nút
 * "Chỉnh chuông/rung" trong LockIn mở trang cài đặt kênh của hệ thống.
 */
internal object ReminderNotifier {

  const val CHANNEL_ID = "lockin_reminders"
  /** Mọi lần nhắc dùng chung một số: lần nhắc sau THAY lần nhắc trước, không chất đống trên thanh thông báo. */
  private const val REMINDER_ID = 1001
  private const val TEST_ID = 1002
  private const val ORANGE = 0xFFFF8A00.toInt()

  /** Tạo kênh "Nhắc nhở học" mức ưu tiên cao (hiện banner, có chuông). Gọi nhiều lần cũng không sao. */
  fun ensureChannel(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    val nm = context.getSystemService(NotificationManager::class.java)
    if (nm.getNotificationChannel(CHANNEL_ID) != null) return
    val channel = NotificationChannel(CHANNEL_ID, "Nhắc nhở học", NotificationManager.IMPORTANCE_HIGH).apply {
      description = "Nhắc khi tới giờ hẹn mà bạn vẫn chưa học đủ số phút trong ngày."
      enableVibration(true)
    }
    nm.createNotificationChannel(channel)
  }

  /**
   * Thông báo có được hiện ra không: người dùng chưa tắt thông báo của LockIn (Android 13+ còn phải
   * cấp quyền POST_NOTIFICATIONS), và chưa tắt riêng kênh "Nhắc nhở học".
   */
  fun canPost(context: Context): Boolean {
    val nm = context.getSystemService(NotificationManager::class.java)
    if (!nm.areNotificationsEnabled()) return false
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val ch = nm.getNotificationChannel(CHANNEL_ID)
      if (ch != null && ch.importance == NotificationManager.IMPORTANCE_NONE) return false
    }
    return true
  }

  /** Thông báo nhắc học. Chạm vào, hoặc bấm nút "Mở app học", thì mở app học chính. */
  fun showReminder(context: Context, title: String, text: String, studyPackage: String?) =
    post(context, REMINDER_ID, title, text, studyPackage)

  /** Thông báo thử (nút trong Cài đặt): để nghe thử chuông/rung và kiểm tra quyền thông báo. */
  fun showTest(context: Context, text: String, studyPackage: String?) =
    post(context, TEST_ID, "LockIn: thông báo thử", text, studyPackage)

  /** Đã học đủ thì gỡ lời nhắc cũ trên thanh thông báo (nếu còn), để không nhắc sai. */
  fun cancelReminder(context: Context) {
    context.getSystemService(NotificationManager::class.java).cancel(REMINDER_ID)
  }

  private fun post(context: Context, id: Int, title: String, text: String, studyPackage: String?) {
    ensureChannel(context)
    val open = openStudyIntent(context, studyPackage)
    val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      Notification.Builder(context, CHANNEL_ID)
    } else {
      @Suppress("DEPRECATION")
      Notification.Builder(context).setPriority(Notification.PRIORITY_HIGH)
    }
    val notification = builder
      .setSmallIcon(R.drawable.lockin_ic_notification)
      .setColor(ORANGE)
      .setContentTitle(title)
      .setContentText(text)
      .setStyle(Notification.BigTextStyle().bigText(text))
      .setCategory(Notification.CATEGORY_REMINDER)
      .setShowWhen(true)
      .setAutoCancel(true) // chạm vào thì thông báo tự biến mất
      .setContentIntent(open)
      .addAction(
        Notification.Action.Builder(
          Icon.createWithResource(context, R.drawable.lockin_ic_notification), "Mở app học", open,
        ).build(),
      )
      .build()
    context.getSystemService(NotificationManager::class.java).notify(id, notification)
  }

  /**
   * Lệnh "mở app học chính" gắn vào thông báo. Chưa có app học (hoặc app học đã bị gỡ) thì mở LockIn.
   * FLAG_IMMUTABLE: app khác không sửa được lệnh này (Android 12+ bắt buộc phải khai báo).
   */
  private fun openStudyIntent(context: Context, studyPackage: String?): PendingIntent {
    val pm = context.packageManager
    val launch = studyPackage?.let { pm.getLaunchIntentForPackage(it) }
      ?: pm.getLaunchIntentForPackage(context.packageName)
      ?: Intent()
    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return PendingIntent.getActivity(
      context, 0, launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
  }
}
