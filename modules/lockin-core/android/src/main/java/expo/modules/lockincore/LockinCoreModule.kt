package expo.modules.lockincore

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import java.util.TimeZone
import expo.modules.kotlin.exception.CodedException
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import expo.modules.kotlin.records.Field
import expo.modules.kotlin.records.Record

/**
 * Cầu nối TypeScript ↔ Kotlin (DESIGN mục 7).
 *
 * File này chỉ "đi dây": nhận lời gọi từ TypeScript, chuyển cho lớp làm việc thật
 * (LockinRepository, InstalledAppsReader...), rồi đổi kết quả sang dạng JavaScript hiểu được.
 *
 * Hai kiểu hàm:
 *  - Function:      chạy NGAY trên luồng JavaScript và trả kết quả liền. Chỉ dùng cho việc rất nhanh.
 *  - AsyncFunction: trả về Promise và chạy ở luồng phụ, để giao diện không bị đứng khi
 *                   phải đọc nhật ký hay vẽ icon.
 */
class LockinCoreModule : Module() {

  // Context = "giấy thông hành" để gọi các dịch vụ của Android. Lấy từ React Native.
  private val context: Context
    get() = appContext.reactContext ?: throw IllegalStateException("LockIn: React context chưa sẵn sàng")

  override fun definition() = ModuleDefinition {
    Name("LockinCore")

    // Mỗi lần mở LockIn (JavaScript khởi động): tạo kênh thông báo và hẹn lại báo thức nhắc học.
    // Lưới an toàn: nếu báo thức bị mất (ví dụ LockIn bị "Buộc dừng", Android xóa luôn báo thức)
    // thì chỉ cần mở LockIn là báo thức được hẹn lại.
    OnCreate {
      try {
        ReminderNotifier.ensureChannel(context)
        ReminderAlarms.reschedule(context)
        // Bản 8: bật gác cổng (dịch vụ nền). Cũng là lưới an toàn nếu gác cổng bị "Buộc dừng".
        GatekeeperService.start(context)
      } catch (t: Throwable) {
        Log.e("LockIn", "Lỗi khi hẹn báo thức lúc mở app", t)
      }
    }

    // Phiên bản của bản build đang cài (dùng ở màn Cài đặt và để kiểm tra cập nhật APK).
    Function("getBuildInfo") {
      val pm = context.packageManager
      val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
      } else {
        @Suppress("DEPRECATION")
        pm.getPackageInfo(context.packageName, 0)
      }
      val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        info.longVersionCode
      } else {
        @Suppress("DEPRECATION")
        info.versionCode.toLong()
      }
      mapOf("versionName" to (info.versionName ?: "?"), "versionCode" to versionCode.toDouble())
    }

    // ---------- Quyền ----------

    AsyncFunction("getPermissionStatus") {
      val ctx = context
      mapOf(
        "usageAccess" to UsageReader(ctx).hasUsageAccess(),
        // Bản 8: "Hiển thị trên ứng dụng khác", để gác cổng mở được màn khóa từ nền (thay cho Trợ năng).
        "overlay" to Settings.canDrawOverlays(ctx),
        // Thông báo: đã cho phép (Android 13+ phải hỏi) và chưa tắt kênh "Nhắc nhở học".
        "notifications" to ReminderNotifier.canPost(ctx),
        // Pin "Không hạn chế": Android/Samsung không "ru ngủ" LockIn (DESIGN 9.2 bước 6).
        "batteryUnrestricted" to ctx.getSystemService(PowerManager::class.java)
          .isIgnoringBatteryOptimizations(ctx.packageName),
        // Báo thức chính xác: có sẵn nhờ USE_EXACT_ALARM, dòng này để phát hiện nếu bị thu hồi.
        "exactAlarm" to ReminderAlarms.canScheduleExact(ctx.getSystemService(AlarmManager::class.java)),
      )
    }

    // Mở đúng trang Cài đặt để người dùng tự bật quyền (app không tự bật thay được).
    Function("openSettings") { kind: String ->
      when (kind) {
        "usage" -> openSettingsPage(
          Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:${context.packageName}")),
          // Một số máy không có trang riêng cho từng app, khi đó mở danh sách chung.
          fallback = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS),
        )
        // Trang "Hiển thị trên ứng dụng khác" của riêng LockIn (bản 8, thay cho trang Trợ năng).
        "overlay" -> openSettingsPage(
          Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")),
          fallback = appInfoIntent(),
        )
        // Trang thông báo của LockIn.
        "notifications" -> openSettingsPage(notificationSettingsIntent(), fallback = appInfoIntent())
        // Trang của riêng kênh "Nhắc nhở học": chỉnh chuông, rung (DESIGN 5.8).
        "channel" -> {
          ReminderNotifier.ensureChannel(context)
          val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
              .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
              .putExtra(Settings.EXTRA_CHANNEL_ID, ReminderNotifier.CHANNEL_ID)
          } else {
            appInfoIntent()
          }
          openSettingsPage(intent, fallback = notificationSettingsIntent())
        }
        "battery" -> openSettingsPage(batteryIntent(), fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        // Trang thông tin app: nơi có "Cho phép cài đặt bị hạn chế" và mục Pin (DESIGN 9.2).
        "appInfo" -> openSettingsPage(appInfoIntent())
        else -> throw UnknownSettingsKindException(kind)
      }
    }

    // ---------- App ----------

    // Danh sách app đã cài (kèm đường dẫn icon). Chạy ở luồng phụ vì vẽ icon mất vài trăm mili giây.
    AsyncFunction("getInstalledApps") {
      InstalledAppsReader(context).read().map {
        mapOf(
          "packageName" to it.packageName,
          "label" to it.label,
          "iconPath" to it.iconPath,
          "isSystem" to it.isSystem,
        )
      }
    }

    // ---------- Quy tắc app và cài đặt ----------

    AsyncFunction("getRules") {
      repo().getRules().map { it.toMap() }
    }

    // Thay TOÀN BỘ danh sách quy tắc (app không có trong danh sách trở về "Bình thường").
    AsyncFunction("saveRules") { rules: List<AppRuleRecord> ->
      repo().saveRules(rules.map { it.toRule() })
      // Có thể vừa thêm / bỏ app Giới hạn: báo gác cổng tính lại (bật lên, hoặc tự tắt nếu hết app Giới hạn).
      GatekeeperService.start(context)
    }

    AsyncFunction("getSettings") {
      repo().getSettings().toMap()
    }

    // Nhận một phần cài đặt. Dùng Map (không dùng Record) để phân biệt "không gửi mục này"
    // với "gửi giá trị null" (ví dụ primaryStudyApp = null nghĩa là dùng app học đầu tiên).
    // Lưu xong thì hẹn lại báo thức ngay (giờ nhắc có thể vừa đổi), DESIGN 5.8.
    AsyncFunction("saveSettings") { patch: Map<String, Any?> ->
      repo().saveSettings(patch)
      ReminderAlarms.reschedule(context)
      // Mục tiêu hay giờ bắt đầu khóa có thể vừa đổi: gác cổng tính lại lúc nào cần theo dõi.
      GatekeeperService.start(context)
      // Trả về "không có gì" (Promise<void>). Nếu bỏ dòng này, hàm sẽ trả về mốc vừa hẹn (một đối tượng
      // Kotlin JavaScript không đọc được) và TypeScript nhận lỗi dù cài đặt đã được lưu.
      Unit
    }

    // ---------- Dữ liệu ngày (mọi hàm đều chốt sổ trước khi trả kết quả) ----------

    AsyncFunction("getToday") {
      val t = repo().getToday()
      // Lưới an toàn (bản 8): mỗi lần giao diện đọc "Hôm nay" (mở app, quay lại app) thì bật lại gác cổng
      // nếu nó đã bị Android dọn. Đang chạy rồi thì chỉ là nhắc nó tính lại, rất nhẹ.
      GatekeeperService.start(context)
      val r = t.row
      mapOf(
        "date" to r.date,
        "baseMin" to r.baseMin,
        "targetMin" to r.targetMin,
        "debtMin" to r.debtMin,
        "studiedSec" to r.studiedSec.toDouble(),
        "met" to r.met,
        "emergencyUsed" to r.emergencyUsed,
        "emergencyLeft" to t.emergencyLeft,
        // Bản 6 (DESIGN 5.12): lần siết luật vừa làm còn được hoàn tác đến lúc nào (null = không có).
        "undoUntilMs" to t.undoUntilMs?.toDouble(),
      )
    }

    AsyncFunction("getHistory") { from: String, to: String ->
      repo().getHistory(from, to).map {
        mapOf(
          "date" to it.date,
          "baseMin" to it.baseMin,
          "targetMin" to it.targetMin,
          "studiedSec" to it.studiedSec.toDouble(),
          "emergencyUsed" to it.emergencyUsed,
          "closed" to it.closed,
        )
      }
    }

    // ---------- Hành động ----------

    // Người dùng vừa vượt qua thử thách ở màn "Mở khẩn cấp" (DESIGN 5.7): cấp phiên rồi mở app đó.
    // Trả về { ok, reason?, untilMs? }. ok = false thì KHÔNG mở app (hết lượt / app không bị giới hạn).
    AsyncFunction("grantEmergencyUnlock") { packageName: String ->
      // Kiểm tra mở được app TRƯỚC khi cấp, để không mất lượt khi app đã bị gỡ.
      launchIntent(packageName)
      when (val r = repo().grantEmergency(packageName)) {
        is EmergencyPolicy.Result.Granted -> {
          launch(packageName)
          mapOf("ok" to true, "untilMs" to r.untilMs.toDouble())
        }
        // Đang trong phiên cũ, hoặc app không còn bị khóa: mở app luôn, không tốn lượt.
        is EmergencyPolicy.Result.NotNeeded -> {
          launch(packageName)
          mapOf("ok" to true, "untilMs" to r.untilMs?.toDouble())
        }
        is EmergencyPolicy.Result.Refused -> mapOf("ok" to false, "reason" to r.reason.name)
      }
    }

    // Mở một app bất kỳ theo package name (DESIGN 7: launchApp), ví dụ nút "Mở app học".
    Function("launchApp") { packageName: String ->
      launch(packageName)
    }

    // ---------- Nhắc nhở ----------

    // Gửi thông báo thử ngay (nghe thử chuông/rung). Trả về false nếu thông báo của LockIn đang bị tắt.
    AsyncFunction("sendTestNotification") {
      val ctx = context
      if (!ReminderNotifier.canPost(ctx)) return@AsyncFunction false
      val r = repo().getToday().row
      val status = if (r.met) {
        "Hôm nay đã đủ: học ${r.studiedSec / 60}/${r.targetMin} phút."
      } else {
        "Hôm nay còn thiếu ${LockDecider.missingMin(r.studiedSec, r.targetMin)} phút (mục tiêu ${r.targetMin} phút)."
      }
      ReminderNotifier.showTest(ctx, "Nhắc nhở học sẽ hiện giống thông báo này. $status", repo().studyPackage())
      true
    }

    // ---------- Nhật ký gác cổng (DESIGN 5.10) ----------

    AsyncFunction("getGatekeeperStatus") {
      val ctx = context
      val r = repo()
      val now = System.currentTimeMillis()
      // "Hoạt động gần nhất": lần cuối gác cổng nhận sự kiện, hoặc dòng nhật ký mới nhất nếu tiến trình
      // vừa khởi động lại (chưa có sự kiện nào trong bộ nhớ).
      val last = listOfNotNull(GatekeeperService.lastEventAtMs, r.lastLogAt()).maxOrNull()
      // Bản 8: gác cổng chạy được khi có đủ 2 quyền (đọc nhật ký, mở màn khóa từ nền) và dịch vụ đang chạy.
      // Chưa có app Giới hạn thì dịch vụ cố ý nghỉ ("idle"), không phải bị tắt.
      val idle = !GatekeeperService.running && !r.hasRestricted()
      val permsOk = UsageReader(ctx).hasUsageAccess() && Settings.canDrawOverlays(ctx)
      val next = ReminderPlanner.nextAfter(r.getSettings().reminderTimes, now, TimeZone.getDefault())
      mapOf(
        "enabled" to (permsOk && (GatekeeperService.running || idle)),
        "idle" to idle,
        "lastEventAt" to last?.toDouble(),
        "nextReminderAt" to next?.atMs?.toDouble(),
      )
    }

    // Dòng mới nhất trước. limit mặc định 500 (cũng là số dòng tối đa được giữ).
    AsyncFunction("getGatekeeperLog") { limit: Int? ->
      repo().getLog(limit ?: 500).map {
        mapOf(
          "atMs" to it.atMs.toDouble(),
          "type" to it.type,
          "package" to it.packageName,
          "detail" to it.detail,
        )
      }
    }

    AsyncFunction("clearGatekeeperLog") {
      repo().clearLog()
    }

    // ---------- Sao lưu (DESIGN 7) ----------

    // Xuất toàn bộ dữ liệu học ra chữ JSON (có schemaVersion). Việc lưu thành file do TypeScript làm.
    AsyncFunction("exportData") {
      repo().exportJson()
    }

    // Xuất rồi lưu luôn thành file trong Download/LockIn (một chạm, không cần chọn thư mục).
    // Trả về đường dẫn để hiện cho người dùng.
    AsyncFunction("saveBackupToDownloads") { fileName: String ->
      DownloadsWriter.save(context, fileName, repo().exportJson())
    }

    // Nhập bản sao lưu: kiểm tra hết rồi mới thay TOÀN BỘ dữ liệu. Giờ nhắc có thể đã đổi nên hẹn lại báo thức.
    AsyncFunction("importData") { json: String ->
      repo().importJson(json)
      ReminderAlarms.reschedule(context)
      GatekeeperService.start(context)
      Unit
    }
  }

  // ----- Hàm phụ -----

  private fun repo() = LockinRepository.get(context)

  /**
   * Mở app [packageName] (màn hình chính của app đó). Mở "từ" màn hình LockIn đang hiện nếu có,
   * nếu không thì thêm cờ NEW_TASK như Android yêu cầu. App đã bị gỡ thì báo lỗi về TypeScript.
   */
  private fun launch(packageName: String) {
    val intent = launchIntent(packageName)
    val activity = appContext.currentActivity
    if (activity != null) activity.startActivity(intent)
    else context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
  }

  private fun launchIntent(packageName: String): Intent =
    context.packageManager.getLaunchIntentForPackage(packageName) ?: throw AppNotFoundException(packageName)

  private fun appInfoIntent() =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))

  private fun notificationSettingsIntent(): Intent =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    } else {
      appInfoIntent()
    }

  /**
   * Pin: nếu LockIn còn bị tối ưu pin thì hiện hộp thoại của Android "Cho phép chạy nền?" (bấm Cho phép
   * là xong). Đã "Không hạn chế" rồi thì mở trang thông tin app (có mục Pin) để người dùng xem lại.
   * SuppressLint: Play Store hạn chế hộp thoại này, nhưng LockIn không lên Play Store.
   */
  @SuppressLint("BatteryLife")
  private fun batteryIntent(): Intent {
    val pm = context.getSystemService(PowerManager::class.java)
    return if (pm.isIgnoringBatteryOptimizations(context.packageName)) {
      appInfoIntent()
    } else {
      Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
    }
  }

  /**
   * Mở một trang Cài đặt. Nếu đang có màn hình LockIn thì mở "từ" màn hình đó (nút Back sẽ quay về
   * LockIn). Nếu không thì phải thêm cờ NEW_TASK, vì Android bắt buộc như vậy khi mở từ ngoài màn hình.
   */
  private fun openSettingsPage(intent: Intent, fallback: Intent? = null) {
    val activity = appContext.currentActivity
    fun start(i: Intent) {
      if (activity != null) activity.startActivity(i)
      else context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    try {
      start(intent)
    } catch (e: ActivityNotFoundException) {
      if (fallback == null) throw e
      start(fallback)
    }
  }
}

/** Quy tắc app gửi từ TypeScript (kiểu AppRule ở DESIGN mục 7). Expo tự chép từng trường sang. */
class AppRuleRecord : Record {
  @Field val packageName: String = ""
  @Field val label: String = ""
  @Field val type: String = ""
  @Field val lockUntilKpi: Boolean = true
  @Field val dailyLimitMin: Int? = null

  fun toRule() = AppRule(packageName, label, type, lockUntilKpi, dailyLimitMin)
}

private fun AppRule.toMap() = mapOf(
  "packageName" to packageName,
  "label" to label,
  "type" to type,
  "lockUntilKpi" to lockUntilKpi,
  "dailyLimitMin" to dailyLimitMin,
)

private fun AppSettings.toMap() = mapOf(
  "baseTargetMin" to baseTargetMin,
  "debtMode" to debtMode,
  "reminderTimes" to reminderTimes,
  "emergencyPerDay" to emergencyPerDay,
  "emergencyMinutes" to emergencyMinutes,
  "commitmentText" to commitmentText,
  "primaryStudyApp" to primaryStudyApp,
  "lockStartTime" to lockStartTime,
)

/** Lỗi gửi về TypeScript khi app cần mở không có (đã bị gỡ, hoặc không có màn hình chính). */
internal class AppNotFoundException(pkg: String) :
  CodedException("ERR_APP_NOT_FOUND", "Không mở được app '$pkg' (có thể đã bị gỡ)", null)

/** Lỗi gửi về TypeScript khi gọi openSettings với loại trang không hỗ trợ. */
internal class UnknownSettingsKindException(kind: String) :
  CodedException("ERR_SETTINGS_KIND", "Không biết trang cài đặt '$kind'", null)
