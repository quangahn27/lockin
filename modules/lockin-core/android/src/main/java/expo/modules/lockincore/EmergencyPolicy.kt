package expo.modules.lockincore

/**
 * EmergencyPolicy: lớp THUẦN quyết định có CẤP phiên mở khẩn cấp hay không (DESIGN 5.7).
 *
 * Giống LockDecider, lớp này không đụng tới Android: mọi dữ liệu được truyền vào từ ngoài,
 * nên chạy được unit test trên máy Mac. Phần ghi Sổ, ghi nhật ký và mở app do
 * LockinRepository và LockinCoreModule làm.
 */
object EmergencyPolicy {

  /** Lý do từ chối, cũng là chữ gửi về TypeScript (DESIGN 7: reason?: 'NO_QUOTA' | 'NOT_RESTRICTED'). */
  enum class Refusal {
    /** App không thuộc nhóm bị giới hạn: không có gì để "mở khẩn cấp". */
    NOT_RESTRICTED,
    /** Hôm nay đã dùng hết lượt (hoặc số lượt mỗi ngày đang đặt là 0). */
    NO_QUOTA,
  }

  sealed class Result {
    /** Cấp phiên mới: ghi hạn [untilMs] và tăng số lần đã dùng của hôm nay lên [usedAfter]. */
    data class Granted(val untilMs: Long, val usedAfter: Int) : Result()

    /**
     * Không cần cấp, cứ mở app, KHÔNG tốn lượt:
     *  - app đang trong một phiên khẩn cấp chưa hết hạn ([untilMs] = hạn của phiên đó), ví dụ người dùng
     *    bấm nút xác nhận 2 lần liên tiếp;
     *  - app hiện không bị khóa ([untilMs] = null), ví dụ vừa học đủ trong lúc đang ở màn thử thách.
     * Lý do: quyết định #25, mở khẩn cấp chỉ dành cho app ĐANG BỊ CHẶN.
     */
    data class NotNeeded(val untilMs: Long?) : Result()

    data class Refused(val reason: Refusal) : Result()
  }

  /**
   * @param rule quy tắc của app (null = app "Bình thường").
   * @param blockedWithoutEmergency gác cổng có khóa app này không nếu KHÔNG tính phiên khẩn cấp
   *   (kết quả của LockDecider với emergencyUntilMs = null).
   * @param activeUntilMs hạn của phiên khẩn cấp đang lưu cho app này (có thể đã hết hạn).
   * @param row dòng Sổ mới nhất; [today] là ngày địa phương hiện tại ("YYYY-MM-DD").
   */
  fun decide(
    rule: AppRule?,
    blockedWithoutEmergency: Boolean,
    activeUntilMs: Long?,
    nowMs: Long,
    row: DayRow,
    today: String,
    perDay: Int,
    minutes: Int,
  ): Result {
    if (rule == null || rule.type != AppRule.RESTRICTED) return Result.Refused(Refusal.NOT_RESTRICTED)
    if (activeUntilMs != null && activeUntilMs > nowMs) return Result.NotNeeded(activeUntilMs)
    if (!blockedWithoutEmergency) return Result.NotNeeded(null)
    if (left(perDay, row, today) <= 0) return Result.Refused(Refusal.NO_QUOTA)
    return Result.Granted(untilMs = nowMs + minutes * 60_000L, usedAfter = row.emergencyUsed + 1)
  }

  /**
   * Số lượt mở khẩn cấp còn lại hôm nay (tính ra, không lưu).
   * Dòng mới nhất không phải hôm nay (đồng hồ máy bị lùi, DESIGN 5.4) thì coi như hết lượt: không
   * được ghi vào dòng đó, và nếu cho mở mà không đếm lượt thì chỉnh lùi giờ là mở được vô hạn.
   */
  fun left(perDay: Int, row: DayRow, today: String): Int =
    if (row.date != today || row.closed) 0 else (perDay - row.emergencyUsed).coerceAtLeast(0)
}
