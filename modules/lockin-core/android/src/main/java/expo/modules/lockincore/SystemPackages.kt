package expo.modules.lockincore

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.inputmethod.InputMethodManager

/**
 * SystemPackages: biết app nào là "của hệ thống" để gác cổng không đụng vào (DESIGN 5.1, 5.5 bước 1).
 *
 * Có 2 nhóm:
 *  - BẢO VỆ (protected): LockIn, Cài đặt, launcher (màn hình chính), System UI.
 *    Gác cổng không bao giờ khóa các app này, và không cho đưa chúng vào nhóm "Bị giới hạn".
 *    Lý do: khóa nhầm Cài đặt hay màn hình chính thì người dùng bị kẹt, không tắt được gì nữa.
 *  - LỚP PHỦ (overlay): System UI (thanh thông báo, màn khóa máy), bàn phím, hộp thoại của Android
 *    (xin quyền, chia sẻ, cài app). Các cửa sổ này nổi LÊN TRÊN app đang dùng, không có nghĩa là
 *    người dùng đã chuyển sang app khác. Ví dụ đang xem YouTube mà kéo thanh thông báo xuống, hoặc
 *    YouTube hiện hộp thoại xin quyền, thì vẫn tính là đang ở YouTube.
 *
 * Tên launcher và bàn phím khác nhau giữa các máy (Samsung, Pixel...), nên phải hỏi Android chứ không
 * ghi cứng. Kết quả được nhớ 60 giây cho đỡ tốn công hỏi lại.
 */
internal class SystemPackages(private val context: Context) {

  data class Snapshot(val protectedPackages: Set<String>, val overlayPackages: Set<String>)

  @Volatile private var cached: Snapshot? = null
  @Volatile private var cachedAt = 0L

  fun get(): Snapshot {
    val now = SystemClock.elapsedRealtime()
    cached?.let { if (now - cachedAt < CACHE_MS) return it }
    return Snapshot(protectedPackages(), overlayPackages()).also {
      cached = it
      cachedAt = now
    }
  }

  private fun protectedPackages(): Set<String> {
    val out = HashSet<String>()
    out += context.packageName // chính LockIn (kể cả màn khóa)
    out += SYSTEM_UI
    out += SETTINGS
    // App mở khi bấm nút Home = launcher. Máy có thể cài nhiều launcher, lấy hết.
    out += resolvePackages(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
    // App Cài đặt (thường là com.android.settings, hỏi lại cho chắc).
    out += resolvePackages(Intent(Settings.ACTION_SETTINGS))
    return out
  }

  private fun overlayPackages(): Set<String> {
    val out = HashSet<String>()
    out += SYSTEM_UI
    out += ANDROID // hộp thoại hệ thống (chọn app để mở, báo lỗi...)
    out += OVERLAY_FALLBACKS
    val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
    imm?.inputMethodList?.forEach { out += it.packageName } // các bàn phím đã cài
    // Hộp thoại "Cho phép app X ...?" mà app nào cũng có thể bật lên (ví dụ YouTube xin quyền thông báo).
    out += resolvePackages(Intent(ACTION_REQUEST_PERMISSIONS))
    // Bảng chia sẻ / chọn app để mở (Android 14 trở lên tách thành app riêng).
    out += resolvePackages(Intent(Intent.ACTION_CHOOSER))
    return out
  }

  private fun resolvePackages(intent: Intent): List<String> {
    val pm = context.packageManager
    val list: List<ResolveInfo> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()))
    } else {
      @Suppress("DEPRECATION")
      pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
    }
    return list.mapNotNull { it.activityInfo?.packageName }
  }

  companion object {
    private const val CACHE_MS = 60_000L
    private const val SYSTEM_UI = "com.android.systemui"
    private const val SETTINGS = "com.android.settings"
    private const val ANDROID = "android"
    private const val ACTION_REQUEST_PERMISSIONS = "android.content.pm.action.REQUEST_PERMISSIONS"

    /** Tên quen thuộc của các lớp phủ, phòng khi hỏi Android không ra (tên khác nhau giữa các hãng). */
    private val OVERLAY_FALLBACKS = setOf(
      "com.android.permissioncontroller",
      "com.google.android.permissioncontroller",
      "com.android.intentresolver",
      "com.android.packageinstaller",
      "com.google.android.packageinstaller",
    )

    @Volatile private var instance: SystemPackages? = null

    fun get(context: Context): SystemPackages =
      instance ?: synchronized(this) {
        instance ?: SystemPackages(context.applicationContext).also { instance = it }
      }
  }
}
