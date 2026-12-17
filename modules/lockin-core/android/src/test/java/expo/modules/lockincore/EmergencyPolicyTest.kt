package expo.modules.lockincore

import expo.modules.lockincore.EmergencyPolicy.Refusal
import expo.modules.lockincore.EmergencyPolicy.Result.Granted
import expo.modules.lockincore.EmergencyPolicy.Result.NotNeeded
import expo.modules.lockincore.EmergencyPolicy.Result.Refused
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Unit test cho EmergencyPolicy: có cấp phiên mở khẩn cấp hay không (DESIGN 5.7, quyết định #25).
 *
 * Bối cảnh chung: "bây giờ" là 17/12/2026 20:00 giờ Việt Nam, mỗi ngày 2 lượt, mỗi lượt 5 phút.
 */
class EmergencyPolicyTest {

  private val min = 60_000L
  private val now = 1797440400000L + 20 * 60 * min // 17/12/2026 20:00 (+07)
  private val today = "2026-12-17"

  private val tiktok = AppRule("com.ss.android.ugc.trill", "TikTok", AppRule.RESTRICTED, true, null)
  private val study = AppRule("com.openquiz", "OpenQuiz", AppRule.MANDATORY, true, null)

  private fun row(used: Int = 0, date: String = today, closed: Boolean = false) =
    DayRow(date, baseMin = 20, targetMin = 20, studiedSec = 0, emergencyUsed = used, closed = closed)

  private fun decide(
    rule: AppRule? = tiktok,
    blocked: Boolean = true,
    activeUntil: Long? = null,
    row: DayRow = row(),
    perDay: Int = 2,
    minutes: Int = 5,
  ) = EmergencyPolicy.decide(rule, blocked, activeUntil, now, row, today, perDay, minutes)

  // ---------- Cấp được ----------

  @Test
  fun `lan dau trong ngay thi cap 5 phut va tang so lan da dung`() {
    assertEquals(Granted(untilMs = now + 5 * min, usedAfter = 1), decide())
  }

  @Test
  fun `con 1 luot thi van cap duoc`() {
    assertEquals(Granted(untilMs = now + 5 * min, usedAfter = 2), decide(row = row(used = 1)))
  }

  @Test
  fun `phien cu da het han thi cap phien moi`() {
    assertEquals(Granted(untilMs = now + 5 * min, usedAfter = 1), decide(activeUntil = now - min))
  }

  @Test
  fun `phien het han dung luc nay cung tinh la het`() {
    assertEquals(Granted(untilMs = now + 5 * min, usedAfter = 1), decide(activeUntil = now))
  }

  // ---------- Không cần cấp: mở app luôn, KHÔNG tốn lượt ----------

  @Test
  fun `dang trong phien khan cap thi khong ton them luot`() {
    // Ví dụ bấm nút xác nhận 2 lần liên tiếp.
    assertEquals(NotNeeded(now + 3 * min), decide(activeUntil = now + 3 * min))
  }

  @Test
  fun `dang trong phien khan cap thi khong ton luot ke ca khi het luot`() {
    assertEquals(NotNeeded(now + 3 * min), decide(activeUntil = now + 3 * min, row = row(used = 2)))
  }

  @Test
  fun `app khong bi khoa thi khong ton luot`() {
    // Ví dụ vừa học đủ trong lúc đang ở màn thử thách.
    assertEquals(NotNeeded(null), decide(blocked = false))
  }

  // ---------- Từ chối ----------

  @Test
  fun `app binh thuong thi tu choi`() {
    assertEquals(Refused(Refusal.NOT_RESTRICTED), decide(rule = null))
  }

  @Test
  fun `app hoc (bat buoc) thi tu choi`() {
    assertEquals(Refused(Refusal.NOT_RESTRICTED), decide(rule = study))
  }

  @Test
  fun `het luot thi tu choi`() {
    assertEquals(Refused(Refusal.NO_QUOTA), decide(row = row(used = 2)))
  }

  @Test
  fun `so luot moi ngay la 0 thi tu choi`() {
    assertEquals(Refused(Refusal.NO_QUOTA), decide(perDay = 0))
  }

  @Test
  fun `ha so luot xuong thap hon so da dung thi tu choi`() {
    // Đã dùng 2 lượt rồi mới đổi cài đặt xuống 1 lượt/ngày.
    assertEquals(Refused(Refusal.NO_QUOTA), decide(row = row(used = 2), perDay = 1))
  }

  @Test
  fun `dong ho may bi lui thi tu choi de khong mo vo han`() {
    // Dòng mới nhất trong Sổ là ngày 18/12, nhưng đồng hồ máy đang chỉ 17/12.
    assertEquals(Refused(Refusal.NO_QUOTA), decide(row = row(date = "2026-12-18")))
  }

  // ---------- Số lượt còn lại ----------

  @Test
  fun `so luot con lai`() {
    assertEquals(2, EmergencyPolicy.left(2, row(used = 0), today))
    assertEquals(1, EmergencyPolicy.left(2, row(used = 1), today))
    assertEquals(0, EmergencyPolicy.left(2, row(used = 2), today))
    assertEquals(0, EmergencyPolicy.left(1, row(used = 2), today)) // không âm
    assertEquals(0, EmergencyPolicy.left(2, row(date = "2026-12-18"), today))
    assertEquals(0, EmergencyPolicy.left(2, row(closed = true), today))
  }
}
