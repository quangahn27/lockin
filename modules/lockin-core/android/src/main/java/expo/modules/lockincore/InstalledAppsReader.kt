package expo.modules.lockincore

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Build
import java.io.File
import java.io.FileOutputStream

/**
 * InstalledAppsReader: lấy danh sách app đã cài để người dùng chọn app học / app bị giới hạn.
 *
 * Chỉ lấy các app CÓ ICON NGOÀI MÀN HÌNH CHÍNH (app mà người dùng mở được), không lấy các
 * thành phần chạy ngầm của hệ thống. Icon được vẽ ra file PNG nhỏ trong bộ nhớ đệm (cache),
 * vì không gửi thẳng hình ảnh từ Kotlin sang JavaScript được; JS chỉ cần đường dẫn file.
 */
internal class InstalledAppsReader(private val context: Context) {

  data class InstalledApp(
    val packageName: String,
    val label: String,
    val iconPath: String,
    val isSystem: Boolean,
  )

  fun read(): List<InstalledApp> {
    val pm = context.packageManager
    val iconDir = File(context.cacheDir, "app-icons").apply { mkdirs() }

    // "Ai có màn hình khởi động (LAUNCHER)?" Đây là cách màn hình chính tìm các app để hiện icon.
    val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val activities: List<ResolveInfo> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      pm.queryIntentActivities(launcherIntent, PackageManager.ResolveInfoFlags.of(0))
    } else {
      @Suppress("DEPRECATION")
      pm.queryIntentActivities(launcherIntent, 0)
    }

    return activities
      .map { it.activityInfo.applicationInfo }
      .distinctBy { it.packageName }             // một app có thể có nhiều icon, chỉ lấy một lần
      .filter { it.packageName != context.packageName } // bỏ chính LockIn
      .mapNotNull { appInfo ->
        // Một app lỗi (ví dụ đang được gỡ dở) không được làm hỏng cả danh sách.
        try {
          InstalledApp(
            packageName = appInfo.packageName,
            label = appInfo.loadLabel(pm).toString(),
            iconPath = iconFileFor(pm, appInfo, iconDir).let { "file://${it.absolutePath}" },
            isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
          )
        } catch (e: Exception) {
          android.util.Log.w(TAG, "Bỏ qua app ${appInfo.packageName}: ${e.message}")
          null
        }
      }
      .sortedBy { it.label.lowercase() }
  }

  /**
   * Trả về file PNG của icon. Chỉ vẽ lại khi chưa có file, hoặc app vừa được cập nhật
   * (icon có thể đã đổi). Lần mở sau sẽ nhanh hơn vì dùng lại file cũ.
   */
  private fun iconFileFor(pm: PackageManager, appInfo: ApplicationInfo, dir: File): File {
    val file = File(dir, "${appInfo.packageName}.png")
    val lastUpdate = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      pm.getPackageInfo(appInfo.packageName, PackageManager.PackageInfoFlags.of(0)).lastUpdateTime
    } else {
      @Suppress("DEPRECATION")
      pm.getPackageInfo(appInfo.packageName, 0).lastUpdateTime
    }
    if (file.exists() && file.lastModified() >= lastUpdate) return file

    val bitmap = drawableToBitmap(appInfo.loadIcon(pm), ICON_SIZE_PX)
    FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    bitmap.recycle()
    return file
  }

  /** Vẽ icon (có thể là hình vector, hình bo góc...) lên một tấm ảnh vuông kích thước cố định. */
  private fun drawableToBitmap(drawable: Drawable, size: Int): Bitmap {
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    drawable.setBounds(0, 0, size, size)
    drawable.draw(canvas)
    return bitmap
  }

  private companion object {
    const val TAG = "LockIn"
    const val ICON_SIZE_PX = 96
  }
}
