package expo.modules.lockincore

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore

/**
 * Lưu file sao lưu vào thư mục Download/LockIn của máy (DESIGN 7, Phase 7).
 *
 * Vì sao không để người dùng tự chọn thư mục? Từ Android 11, màn chọn thư mục của hệ thống
 * KHÔNG cho chọn thẳng thư mục Download ("Can't use this folder"), người dùng phải tạo
 * thư mục con, rất khó hiểu. Ghi qua MediaStore thì chỉ cần một chạm, không cần xin quyền gì
 * (Android 10 trở lên), và file hiện ngay trong app My Files → Download → LockIn.
 *
 * File trong thư mục Download là file CHUNG của máy, không nằm trong vùng riêng của LockIn,
 * nên gỡ LockIn thì file vẫn còn: đúng thứ cần để cài lại rồi nhập lại.
 */
object DownloadsWriter {
  /** Thư mục con trong Download, để các bản sao lưu nằm gọn một chỗ. */
  private const val FOLDER = "LockIn"

  /**
   * Ghi [text] thành file [fileName] trong Download/LockIn.
   * Trả về đường dẫn để hiện cho người dùng, ví dụ "Download/LockIn/lockin-backup-....json".
   * Trùng tên thì Android tự thêm số vào tên file, không ghi đè bản cũ.
   */
  fun save(context: Context, fileName: String, text: String): String {
    // MediaStore.Downloads chỉ có từ Android 10. Máy thật (S24) và máy ảo đều mới hơn nhiều.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
      throw IllegalStateException("Cần Android 10 trở lên. Hãy dùng nút Chia sẻ để lưu file.")
    }
    val resolver = context.contentResolver
    val values = ContentValues().apply {
      put(MediaStore.Downloads.DISPLAY_NAME, fileName)
      put(MediaStore.Downloads.MIME_TYPE, "application/json")
      put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$FOLDER")
      // "Đang ghi": app khác chưa thấy file cho tới khi ghi xong (không lộ file dở dang).
      put(MediaStore.Downloads.IS_PENDING, 1)
    }
    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
      ?: throw IllegalStateException("Không tạo được file trong thư mục Download")
    try {
      val out = resolver.openOutputStream(uri)
        ?: throw IllegalStateException("Không mở được file để ghi")
      out.use { it.write(text.toByteArray(Charsets.UTF_8)) }
      // Ghi xong: bỏ cờ "đang ghi" để file hiện ra.
      resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
    } catch (e: Exception) {
      // Ghi lỗi giữa chừng thì xóa file dở, không để lại file hỏng làm người dùng tưởng là bản sao lưu.
      runCatching { resolver.delete(uri, null, null) }
      throw e
    }
    // Đọc lại tên thật (Android có thể đã đổi tên khi trùng).
    val savedName = resolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)
      ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
      ?: fileName
    return "Download/$FOLDER/$savedName"
  }
}
