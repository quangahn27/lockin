package expo.modules.lockincore

import android.Manifest
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process

/**
 * UsageReader: phần "đi dây" giữa Nhật ký Android và UsageCalculator.
 *
 * Lớp này làm đúng 2 việc:
 *  1. Kiểm tra LockIn đã được cấp quyền "Truy cập dữ liệu sử dụng" chưa.
 *  2. Chép sự kiện từ Nhật ký Android (UsageStatsManager.queryEvents) ra thành danh sách
 *     UsageCalculator.Event, rồi đưa cho UsageCalculator tính.
 * Mọi logic tính toán nằm ở UsageCalculator (đã có unit test), ở đây không tính gì cả.
 */
internal class UsageReader(private val context: Context) {

  data class Measurement(
    val result: UsageCalculator.Result,
    /**
     * Android có ghi BẤT KỲ sự kiện nào trong khoảng đo không. Không có nghĩa là Android đã xóa
     * dữ liệu cũ (chỉ giữ khoảng một tuần) hoặc máy tắt cả ngày; khi đó kết quả 0 giây là
     * "không biết", không phải "không học", và Sổ sẽ dùng số đã lưu (DESIGN 5.4).
     */
    val hasData: Boolean,
  )

  /**
   * Quyền "Truy cập dữ liệu sử dụng" là quyền ĐẶC BIỆT: không hỏi bằng hộp thoại được, người dùng
   * phải tự bật trong Cài đặt. Android lưu quyền này ở "AppOps", nên phải hỏi AppOpsManager.
   */
  fun hasUsageAccess(): Boolean {
    val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
    val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
    } else {
      @Suppress("DEPRECATION")
      appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
    }
    // MODE_DEFAULT nghĩa là "chưa ai bật/tắt", khi đó Android xét theo quyền khai báo thông thường.
    return if (mode == AppOpsManager.MODE_DEFAULT) {
      context.checkCallingOrSelfPermission(Manifest.permission.PACKAGE_USAGE_STATS) ==
        PackageManager.PERMISSION_GRANTED
    } else {
      mode == AppOpsManager.MODE_ALLOWED
    }
  }

  /** Danh sách sự kiện đã chép ra từ Nhật ký Android. [hasData]: xem giải thích ở Measurement. */
  data class Events(val list: List<UsageCalculator.Event>, val hasData: Boolean)

  /**
   * Đo thời gian của các app [packages] trong khoảng [windowStartMs, windowEndMs]
   * (thường là một ngày: từ 00:00 đến 24:00, hoặc đến "bây giờ" nếu là hôm nay).
   */
  fun measure(packages: Set<String>, windowStartMs: Long, windowEndMs: Long): Measurement {
    val events = readEvents(windowStartMs, windowEndMs)
      ?: return Measurement(UsageCalculator.Result(packages.associateWith { 0L }, 0L), hasData = false)
    return Measurement(UsageCalculator.compute(events.list, packages, windowStartMs, windowEndMs), events.hasData)
  }

  /**
   * Chép sự kiện trong khoảng [windowStartMs, windowEndMs] ra danh sách. Gác cổng dùng hàm này để
   * đọc Nhật ký Android MỘT lần rồi tính cho nhiều nhóm app (app học, app bị giới hạn).
   * Theo DESIGN 5.2: đọc dư 2 giờ trước đầu khoảng để biết app nào đang mở sẵn lúc nửa đêm.
   * Trả về null khi Android không cho đọc (máy vừa khởi động mà chưa mở khóa lần nào).
   * [lookbackMs]: gác cổng bản 8 đọc từng đoạn vài giây mỗi 0,4 giây, không cần đọc dư nên truyền 0.
   */
  fun readEvents(windowStartMs: Long, windowEndMs: Long, lookbackMs: Long = LOOKBACK_MS): Events? {
    val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
    val raw = usm.queryEvents(windowStartMs - lookbackMs, windowEndMs) ?: return null

    val events = ArrayList<UsageCalculator.Event>()
    var hasData = false
    val e = UsageEvents.Event() // dùng lại MỘT đối tượng cho mọi sự kiện, đỡ tốn bộ nhớ
    while (raw.hasNextEvent()) {
      raw.getNextEvent(e)
      if (e.timeStamp in windowStartMs until windowEndMs) hasData = true
      val type = when (e.eventType) {
        UsageEvents.Event.ACTIVITY_RESUMED -> UsageCalculator.Type.RESUMED
        UsageEvents.Event.ACTIVITY_PAUSED -> UsageCalculator.Type.PAUSED
        UsageEvents.Event.ACTIVITY_STOPPED -> UsageCalculator.Type.STOPPED
        UsageEvents.Event.SCREEN_NON_INTERACTIVE -> UsageCalculator.Type.SCREEN_OFF
        UsageEvents.Event.DEVICE_SHUTDOWN -> UsageCalculator.Type.SHUTDOWN
        UsageEvents.Event.DEVICE_STARTUP -> UsageCalculator.Type.STARTUP
        else -> null // các loại khác (đổi cấu hình, thông báo...) không liên quan
      } ?: continue
      events += UsageCalculator.Event(e.timeStamp, type, e.packageName, e.className)
    }
    return Events(events, hasData)
  }

  private companion object {
    const val LOOKBACK_MS = 2 * 60 * 60 * 1000L // 2 giờ
  }
}
