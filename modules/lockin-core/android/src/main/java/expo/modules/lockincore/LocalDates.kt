package expo.modules.lockincore

import java.util.Calendar
import java.util.GregorianCalendar
import java.util.Locale
import java.util.TimeZone

/**
 * LocalDates: lớp THUẦN xử lý "ngày" theo giờ địa phương (DESIGN 5.2: một ngày là 00:00 → 24:00).
 *
 * Ngày được viết thành chuỗi "YYYY-MM-DD" (ví dụ "2026-12-16"). Cách viết này có lợi:
 * so sánh chuỗi cũng chính là so sánh ngày ("2026-12-09" < "2026-12-16"), và dễ đọc trong Sổ.
 *
 * Dùng GregorianCalendar (lịch dương thông thường) chứ không dùng Calendar.getInstance(),
 * vì máy đặt ngôn ngữ Thái sẽ trả về lịch Phật giáo (năm 2569), làm sai ngày.
 * Không dùng java.time vì thư viện đó chỉ có từ Android 8, còn app hỗ trợ từ Android 7.
 */
object LocalDates {

  /** Ngày (theo giờ địa phương [tz]) chứa thời điểm [ms]. */
  fun dateOf(ms: Long, tz: TimeZone): String {
    val cal = GregorianCalendar(tz).apply { timeInMillis = ms }
    return format(cal)
  }

  /** Mốc 00:00 của ngày chứa thời điểm [ms]. */
  fun startOfDayMs(ms: Long, tz: TimeZone): Long = startMs(dateOf(ms, tz), tz)

  /** Mốc 00:00 của ngày [date]. */
  fun startMs(date: String, tz: TimeZone): Long {
    val (y, m, d) = parse(date)
    return GregorianCalendar(tz).apply {
      clear()
      set(y, m - 1, d, 0, 0, 0)
    }.timeInMillis
  }

  /** Mốc kết thúc của ngày [date], tức 00:00 của ngày hôm sau. */
  fun endMs(date: String, tz: TimeZone): Long = startMs(next(date), tz)

  /** Ngày hôm sau. Tự xử lý cuối tháng, cuối năm, năm nhuận. */
  fun next(date: String): String {
    val (y, m, d) = parse(date)
    // Cộng ngày theo giờ UTC để không bị ảnh hưởng bởi múi giờ.
    val cal = GregorianCalendar(TimeZone.getTimeZone("UTC")).apply {
      clear()
      set(y, m - 1, d)
      add(Calendar.DAY_OF_MONTH, 1)
    }
    return format(cal)
  }

  /** Kiểm tra chuỗi có đúng dạng "YYYY-MM-DD" và là ngày có thật không. */
  fun isValid(date: String): Boolean {
    if (!DATE_REGEX.matches(date)) return false
    val (y, m, d) = parse(date)
    val cal = GregorianCalendar(TimeZone.getTimeZone("UTC")).apply {
      isLenient = false // không tự "sửa" ngày 31/02 thành 03/03
      clear()
      set(y, m - 1, d)
    }
    return try {
      cal.timeInMillis
      true
    } catch (e: IllegalArgumentException) {
      false
    }
  }

  private fun parse(date: String): Triple<Int, Int, Int> {
    require(DATE_REGEX.matches(date)) { "Ngày không hợp lệ: '$date' (cần dạng YYYY-MM-DD)" }
    val parts = date.split("-")
    return Triple(parts[0].toInt(), parts[1].toInt(), parts[2].toInt())
  }

  private fun format(cal: Calendar): String = String.format(
    Locale.US, "%04d-%02d-%02d",
    cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH),
  )

  private val DATE_REGEX = Regex("""\d{4}-\d{2}-\d{2}""")
}
