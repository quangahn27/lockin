package expo.modules.lockincore

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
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

    // Phase 1 mới có quyền Truy cập dữ liệu sử dụng; các Phase sau sẽ thêm các quyền khác vào đây.
    AsyncFunction("getPermissionStatus") {
      mapOf("usageAccess" to UsageReader(context).hasUsageAccess())
    }

    // Mở đúng trang Cài đặt để người dùng tự bật quyền (app không tự bật thay được).
    Function("openSettings") { kind: String ->
      when (kind) {
        "usage" -> openSettingsPage(
          Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:${context.packageName}")),
          // Một số máy không có trang riêng cho từng app, khi đó mở danh sách chung.
          fallback = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS),
        )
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
    }

    AsyncFunction("getSettings") {
      repo().getSettings().toMap()
    }

    // Nhận một phần cài đặt. Dùng Map (không dùng Record) để phân biệt "không gửi mục này"
    // với "gửi giá trị null" (ví dụ primaryStudyApp = null nghĩa là dùng app học đầu tiên).
    AsyncFunction("saveSettings") { patch: Map<String, Any?> ->
      repo().saveSettings(patch)
    }

    // ---------- Dữ liệu ngày (mọi hàm đều chốt sổ trước khi trả kết quả) ----------

    AsyncFunction("getToday") {
      val t = repo().getToday()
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
  }

  // ----- Hàm phụ -----

  private fun repo() = LockinRepository.get(context)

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
)

/** Lỗi gửi về TypeScript khi gọi openSettings với loại trang không hỗ trợ. */
internal class UnknownSettingsKindException(kind: String) :
  CodedException("ERR_SETTINGS_KIND", "Không biết trang cài đặt '$kind'", null)
