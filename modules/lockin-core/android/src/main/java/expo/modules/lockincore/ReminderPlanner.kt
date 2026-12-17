package expo.modules.lockincore

import java.util.GregorianCalendar
import java.util.TimeZone

/**
 * ReminderPlanner: lớp THUẦN cho phần nhắc nhở (DESIGN 5.8). Không đụng tới Android nên chạy được
 * unit test trên máy Mac.
 *
 * Hai việc:
 *  1. nextAfter: từ danh sách giờ nhắc (ví dụ ["20:00", "21:30"]), tìm mốc nhắc KẾ TIẾP sau một thời điểm.
 *     App chỉ hẹn MỘT báo thức (mốc gần nhất); báo thức nổ xong thì hẹn mốc kế tiếp. Cách này đơn giản
 *     hơn hẹn mỗi mốc một báo thức, và đổi danh sách giờ nhắc lúc nào cũng chỉ cần hẹn lại một lần.
 *  2. decide: báo thức nổ rồi thì gửi thông báo hay bỏ qua, và nội dung thông báo là gì.
 */
object ReminderPlanner {

  /** Một mốc nhắc cụ thể: giờ "HH:MM" và thời điểm thật (mili giây) của lần nhắc đó. */
  data class Slot(val time: String, val atMs: Long)

  /** Kết quả khi báo thức nổ. */
  sealed class Outcome {
    /** Gửi thông báo. [detail] là dòng ghi vào nhật ký gác cổng (REMINDER_SENT). */
    data class Send(val missingMin: Int, val title: String, val text: String, val detail: String) : Outcome()

    /** Không gửi. [met] = true nếu lý do là đã đủ mục tiêu. [detail] ghi vào nhật ký (REMINDER_SKIPPED). */
    data class Skip(val met: Boolean, val detail: String) : Outcome()
  }

  /**
   * Mốc nhắc gần nhất SAU thời điểm [afterMs] (không tính đúng bằng [afterMs], để báo thức vừa nổ
   * không tự hẹn lại chính nó). Trả về null nếu danh sách giờ nhắc trống.
   * Giờ không đúng dạng HH:MM thì bỏ qua (Kotlin đã kiểm tra lúc lưu, đây chỉ là lưới an toàn).
   */
  fun nextAfter(times: List<String>, afterMs: Long, tz: TimeZone): Slot? {
    val valid = times.filter { TIME_REGEX.matches(it) }
    if (valid.isEmpty()) return null
    val today = LocalDates.dateOf(afterMs, tz)
    var best: Slot? = null
    // Xét hôm nay và ngày mai là đủ: mốc nào hôm nay đã qua thì chắc chắn có lại vào ngày mai.
    for (date in listOf(today, LocalDates.next(today))) {
      for (time in valid) {
        val at = atMs(date, time, tz)
        if (at > afterMs && (best == null || at < best.atMs)) best = Slot(time, at)
      }
    }
    return best
  }

  /** Thời điểm (mili giây) của giờ [time] "HH:MM" vào ngày [date] "YYYY-MM-DD", theo giờ địa phương. */
  fun atMs(date: String, time: String, tz: TimeZone): Long {
    val start = LocalDates.startMs(date, tz)
    val (h, m) = time.split(":").map { it.toInt() }
    // Dùng lịch (không cộng thẳng h*3600 giây) để đúng cả ở nơi có giờ mùa hè, nơi một ngày có thể dài 23 hoặc 25 giờ.
    return GregorianCalendar(tz).apply {
      timeInMillis = start
      set(java.util.Calendar.HOUR_OF_DAY, h)
      set(java.util.Calendar.MINUTE, m)
    }.timeInMillis
  }

  /**
   * Báo thức của mốc [slotTime] (hẹn lúc [scheduledAtMs]) vừa nổ lúc [nowMs]. Dòng Sổ [row] đã được
   * chốt sổ và tính lại số phút học ngay trước đó. Quyết định có nhắc hay không (DESIGN 5.8:
   * "chỉ gửi thông báo nếu còn thiếu").
   */
  fun decide(slotTime: String, scheduledAtMs: Long, nowMs: Long, row: DayRow, tz: TimeZone): Outcome {
    val today = LocalDates.dateOf(nowMs, tz)
    // Máy ngủ quá lâu, báo thức 23:59 tới lúc 00:01 hôm sau: nhắc lúc này sẽ nói về ngày mới vừa
    // bắt đầu (mới học 0 phút), gây hiểu nhầm. Bỏ qua.
    if (LocalDates.dateOf(scheduledAtMs, tz) != today) {
      return Outcome.Skip(false, "Mốc $slotTime: báo thức đến trễ sang ngày mới, bỏ qua")
    }
    // Đồng hồ máy bị lùi: dòng mới nhất trong Sổ không phải hôm nay (DESIGN 5.4). Không có số liệu đúng để nhắc.
    if (row.date != today) {
      return Outcome.Skip(false, "Mốc $slotTime: đồng hồ máy đang lùi so với Sổ (${row.date}), bỏ qua")
    }
    val studiedMin = row.studiedSec / 60
    if (row.met) {
      return Outcome.Skip(true, "Mốc $slotTime: đã đủ, học $studiedMin/${row.targetMin} phút")
    }
    val missing = LockDecider.missingMin(row.studiedSec, row.targetMin)
    val debt = if (row.debtMin > 0) " (gồm ${row.debtMin} phút nợ)" else ""
    return Outcome.Send(
      missingMin = missing,
      title = "Còn thiếu $missing phút học",
      text = "Mục tiêu hôm nay ${row.targetMin} phút$debt",
      detail = "Mốc $slotTime: còn thiếu $missing phút, học $studiedMin/${row.targetMin} phút",
    )
  }

  private val TIME_REGEX = Regex("""([01]\d|2[0-3]):[0-5]\d""")
}
