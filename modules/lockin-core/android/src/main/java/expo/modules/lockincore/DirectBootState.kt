package expo.modules.lockincore

import android.content.Context
import android.os.UserManager

/**
 * DirectBootState: những gì LockIn đọc được LÚC MÁY CHƯA MỞ KHÓA lần đầu sau khi khởi động
 * (DESIGN 5.5, bản 9, quyết định #34). Luật dùng các giá trị này nằm ở BootPolicy.
 *
 * Android chia dữ liệu của app làm hai vùng:
 *  - vùng chính (Sổ SQLite, cài đặt...): bị khóa cho tới khi người dùng nhập mã PIN lần đầu;
 *  - vùng "đọc được khi máy còn khóa" (device protected storage): dùng được ngay từ màn hình khóa.
 *
 * Ở vùng thứ hai LockIn chỉ giữ ĐÚNG MỘT cờ: "gác cổng có việc không" (có app Giới hạn). Không giữ quy
 * tắc hay số liệu học ở đây, vì vùng này kém an toàn hơn và không cần.
 */
object DirectBootState {

  private const val PREFS = "lockin_direct_boot"
  private const val KEY_WANTED = "gatekeeper_wanted"

  /** Máy đã mở khóa lần đầu sau khi khởi động chưa (vùng dữ liệu chính dùng được chưa). */
  fun isUnlocked(context: Context): Boolean =
    context.getSystemService(UserManager::class.java)?.isUserUnlocked ?: true

  /** Lần gần nhất LockIn biết: gác cổng có việc (có app Giới hạn). */
  fun gatekeeperWanted(context: Context): Boolean = prefs(context).getBoolean(KEY_WANTED, false)

  /** Ghi lại cờ, chỉ khi đổi (đỡ ghi đĩa mỗi 30 giây). */
  fun setGatekeeperWanted(context: Context, wanted: Boolean) {
    val p = prefs(context)
    if (p.getBoolean(KEY_WANTED, !wanted) != wanted) p.edit().putBoolean(KEY_WANTED, wanted).apply()
  }

  private fun prefs(context: Context) =
    context.createDeviceProtectedStorageContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
