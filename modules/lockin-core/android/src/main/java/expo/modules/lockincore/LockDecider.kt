package expo.modules.lockincore

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * LockDecider: lớp THUẦN quyết định "khóa hay cho qua" một app (DESIGN 5.5, bước 3 → 7).
 *
 * Lớp này không đụng tới Android: mọi dữ liệu (quy tắc, số giây đã học, thời gian đã dùng,
 * giờ hiện tại...) đều được truyền vào từ ngoài. Nhờ vậy chạy được unit test trên máy Mac.
 *
 * Bước 1 (bỏ qua LockIn / launcher / System UI / Cài đặt) và bước 2 (chốt sổ) do phần đi dây
 * (GatekeeperService, LockinRepository) làm trước khi gọi lớp này.
 *
 * Bản 6 thêm bước 3b, "giờ bắt đầu khóa" (DESIGN 5.11): từ 00:00 đến trước giờ này (mặc định 09:00),
 * app bị giới hạn mở tự do, và thời gian dùng trong khoảng đó không tính vào hạn mức.
 */
object LockDecider {

  /** Lý do của quyết định, cũng là chữ ghi vào nhật ký gác cổng (DESIGN 5.10). */
  enum class Reason {
    /** App không thuộc nhóm bị giới hạn → cho qua, không ghi nhật ký. */
    NOT_RESTRICTED,
    /** Chưa tới giờ bắt đầu khóa (DESIGN 5.11) → cho qua. */
    BEFORE_LOCK_START,
    /** Đang trong thời gian mở khẩn cấp → cho qua. */
    EMERGENCY,
    /** Chưa đủ mục tiêu ngày → khóa. */
    KPI,
    /** Đã dùng hết hạn mức phút hôm nay → khóa. */
    LIMIT,
    /** Bị giới hạn nhưng đang thỏa mọi điều kiện → cho qua. */
    OK,
  }

  data class Input(
    /** Quy tắc của app, null nếu app là "Bình thường". */
    val rule: AppRule?,
    val nowMs: Long,
    /** Hạn của phiên mở khẩn cấp (nếu có). */
    val emergencyUntilMs: Long?,
    /** Số giây đã học hôm nay (cộng mọi app bắt buộc). */
    val studiedSec: Long,
    /** Mục tiêu ngày (gốc + nợ), tính bằng phút. */
    val targetMin: Int,
    /**
     * Thời gian app này đã dùng hôm nay, TÍNH TỪ GIỜ BẮT ĐẦU KHÓA (không tính từ 00:00, DESIGN 5.11).
     * null nếu không biết (chưa có quyền đọc nhật ký).
     */
    val usedMs: Long?,
    /** 24:00 hôm nay (= 00:00 ngày mai): lúc này số phút đã dùng app quay về 0. */
    val endOfDayMs: Long,
    /** Giờ bắt đầu khóa của HÔM NAY (mili giây). Trước mốc này thì app mở tự do. */
    val lockStartMs: Long,
    /** Giờ bắt đầu khóa của NGÀY MAI: sau nửa đêm là giờ tự do, nên KPI chỉ cần kiểm tra lại lúc này. */
    val nextLockStartMs: Long,
  )

  sealed class Decision {
    abstract val reason: Reason

    /** Cho qua. [recheckAtMs]: lúc cần kiểm tra lại nếu người dùng vẫn đang ở trong app (null = không cần). */
    data class Allow(override val reason: Reason, val recheckAtMs: Long?) : Decision()

    /** Khóa (lý do KPI hoặc LIMIT). */
    data class Block(override val reason: Reason) : Decision()
  }

  fun decide(input: Input): Decision {
    val rule = input.rule
    // Bước 3: không thuộc nhóm bị giới hạn → cho qua.
    if (rule == null || rule.type != AppRule.RESTRICTED) return Decision.Allow(Reason.NOT_RESTRICTED, null)

    // Bước 3b: chưa tới giờ bắt đầu khóa → cho qua, hẹn kiểm tra lại ĐÚNG giờ bắt đầu khóa. Nhờ vậy đang
    // xem TikTok lúc 08:59 thì 09:00 bị khóa (nếu chưa đủ mục tiêu).
    if (input.nowMs < input.lockStartMs) return Decision.Allow(Reason.BEFORE_LOCK_START, input.lockStartMs)

    // Bước 4: đang mở khẩn cấp → cho qua, hẹn kiểm tra lại đúng lúc hết hạn.
    val until = input.emergencyUntilMs
    if (until != null && until > input.nowMs) return Decision.Allow(Reason.EMERGENCY, until)

    // Bước 5: khóa đến khi đủ KPI mà chưa đủ → khóa.
    if (rule.lockUntilKpi && !kpiMet(input)) return Decision.Block(Reason.KPI)

    // Bước 6: có hạn mức và đã dùng hết → khóa. Không biết đã dùng bao lâu thì không khóa vì lý do này.
    val limitMs = rule.dailyLimitMin?.let { it * 60_000L }
    val used = input.usedMs
    if (limitMs != null && used != null && used >= limitMs) return Decision.Block(Reason.LIMIT)

    // Bước 7: cho qua, và hẹn kiểm tra lại ở mốc gần nhất trong 2 mốc:
    //  - lúc hạn mức sẽ hết, nếu người dùng cứ ở lì trong app (DESIGN 5.5 bước 7). Mốc này rơi sau nửa đêm
    //    thì bỏ: sang ngày mới, số phút đã dùng về 0;
    //  - giờ bắt đầu khóa ngày mai, vì sang ngày mới thì số phút học về 0, và hết giờ tự do là KPI lại
    //    chưa đủ. Đặt giờ bắt đầu khóa là 00:00 thì mốc này chính là nửa đêm (giống bản 5).
    val limitEnd = if (limitMs != null && used != null) {
      (input.nowMs + (limitMs - used)).takeIf { it < input.endOfDayMs }
    } else {
      null
    }
    val kpiRecheck = if (rule.lockUntilKpi) input.nextLockStartMs else null
    return Decision.Allow(Reason.OK, listOfNotNull(limitEnd, kpiRecheck).minOrNull())
  }

  /** Gác cổng bản 8 có cần đọc Nhật ký Android không (DESIGN 5.5, quyết định #33). */
  sealed class Watch {
    /** Cần theo dõi ngay: có thể phải khóa bất cứ lúc nào. */
    object Now : Watch()
    /** Chưa cần, ngủ tới [atMs] rồi tính lại. */
    data class At(val atMs: Long) : Watch()
    /** Không có app bị giới hạn nào: gác cổng tự tắt cho tới khi quy tắc thay đổi. */
    object Never : Watch()
  }

  /**
   * Lúc nào gác cổng phải theo dõi app đang mở (bản 8). Mục đích: không đọc Nhật ký Android mỗi 0,4 giây
   * khi chắc chắn không app nào bị khóa, để đỡ tốn pin.
   *
   *  - Không có app Giới hạn → [Watch.Never].
   *  - Trước giờ bắt đầu khóa (5.11) → mọi app mở tự do, ngủ tới giờ đó.
   *  - Có app nào có hạn mức → luôn theo dõi (hạn mức hết lúc nào cũng được).
   *  - Có app "khóa đến khi đủ mục tiêu" mà chưa đủ [met] → theo dõi.
   *  - Còn lại (đã đủ mục tiêu, không có hạn mức) → không app nào bị khóa tới hết ngày; sang ngày mới
   *    thì tới giờ bắt đầu khóa mới phải khóa lại, nên ngủ tới giờ bắt đầu khóa ngày mai.
   *
   * Học thêm chỉ làm số phút TĂNG, nên "đã đủ" không tự quay về "chưa đủ" trong ngày. Chỉ đổi quy tắc hoặc
   * nâng mục tiêu mới làm thay đổi kết quả, và những lúc đó LockIn gọi gác cổng tính lại ngay.
   */
  fun watchPlan(rules: List<AppRule>, met: Boolean, nowMs: Long, lockStartMs: Long, nextLockStartMs: Long): Watch {
    val restricted = rules.filter { it.type == AppRule.RESTRICTED }
    if (restricted.isEmpty()) return Watch.Never
    if (nowMs < lockStartMs) return Watch.At(lockStartMs)
    if (restricted.any { it.dailyLimitMin != null }) return Watch.Now
    if (!met && restricted.any { it.lockUntilKpi }) return Watch.Now
    return Watch.At(nextLockStartMs)
  }

  /**
   * Giờ bắt đầu khóa [lockStartTime] ("HH:MM") của ngày chứa [nowMs] và của ngày hôm sau, tính bằng mili giây
   * theo giờ địa phương [tz]. Dùng lịch (ReminderPlanner.atMs) nên đúng cả ở nơi có giờ mùa hè.
   */
  fun lockStarts(nowMs: Long, lockStartTime: String, tz: TimeZone): Pair<Long, Long> {
    val today = LocalDates.dateOf(nowMs, tz)
    return ReminderPlanner.atMs(today, lockStartTime, tz) to
      ReminderPlanner.atMs(LocalDates.next(today), lockStartTime, tz)
  }

  /** Đã đủ mục tiêu ngày chưa (DESIGN 5.9: đạt khi studiedSec ≥ targetMin × 60). */
  fun kpiMet(input: Input): Boolean = input.studiedSec >= input.targetMin * 60L

  /** Số phút học còn thiếu, làm tròn lên (thiếu 30 giây vẫn tính là 1 phút). */
  fun missingMin(studiedSec: Long, targetMin: Int): Int {
    val missingSec = targetMin * 60L - studiedSec
    return if (missingSec <= 0) 0 else ((missingSec + 59) / 60).toInt()
  }

  /**
   * Câu mô tả ngắn ghi vào nhật ký gác cổng, ví dụ "KPI: đã học 12/30 phút".
   * Số phút đã học/đã dùng được làm tròn XUỐNG, giống cách hiển thị ở giao diện.
   */
  fun describe(decision: Decision, input: Input, tz: TimeZone): String {
    val studied = "đã học ${input.studiedSec / 60}/${input.targetMin} phút"
    val used = input.usedMs?.let { u -> input.rule?.dailyLimitMin?.let { "đã dùng ${u / 60_000}/$it phút" } }
    return when (decision.reason) {
      Reason.NOT_RESTRICTED -> "không bị giới hạn"
      Reason.BEFORE_LOCK_START -> "trước ${hhmm(input.lockStartMs, tz)}: chưa khóa"
      Reason.EMERGENCY -> "EMERGENCY: mở khẩn cấp đến ${hhmm(input.emergencyUntilMs ?: 0, tz)}"
      Reason.KPI -> "KPI: $studied"
      Reason.LIMIT -> "LIMIT: $used"
      Reason.OK -> {
        val parts = listOfNotNull(
          if (input.rule?.lockUntilKpi == true) "đủ KPI, $studied" else null,
          used,
        )
        if (parts.isEmpty()) "không có điều kiện khóa" else parts.joinToString(" · ")
      }
    }
  }

  private fun hhmm(ms: Long, tz: TimeZone): String =
    SimpleDateFormat("HH:mm", Locale.ROOT).apply { timeZone = tz }.format(Date(ms))
}
