package expo.modules.lockincore

import expo.modules.lockincore.LockDecider.Decision.Allow
import expo.modules.lockincore.LockDecider.Decision.Block
import expo.modules.lockincore.LockDecider.Reason
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.TimeZone

/**
 * Unit test cho LockDecider: quyết định khóa hay cho qua (DESIGN 5.5, bước 3 → 7).
 *
 * Bối cảnh chung: "bây giờ" là 16/12/2026 20:00 giờ Việt Nam, mục tiêu ngày 30 phút.
 */
class LockDeciderTest {

  private val vn = TimeZone.getTimeZone("Asia/Ho_Chi_Minh")
  private val min = 60_000L
  private val midnight16 = 1797354000000L          // 16/12/2026 00:00 (+07)
  private val now = midnight16 + 20 * 60 * min      // 20:00
  private val endOfDay = midnight16 + 24 * 60 * min // 17/12 00:00

  private fun restricted(kpi: Boolean = true, limitMin: Int? = null) =
    AppRule("com.google.android.youtube", "YouTube", AppRule.RESTRICTED, kpi, limitMin)

  private fun input(
    rule: AppRule?,
    studiedMin: Long = 0,
    targetMin: Int = 30,
    usedMin: Long? = 0,
    emergencyUntil: Long? = null,
  ) = LockDecider.Input(
    rule = rule,
    nowMs = now,
    emergencyUntilMs = emergencyUntil,
    studiedSec = studiedMin * 60,
    targetMin = targetMin,
    usedMsToday = usedMin?.let { it * min },
    endOfDayMs = endOfDay,
  )

  private fun decide(i: LockDecider.Input) = LockDecider.decide(i)

  // ---------- Bước 3: app không bị giới hạn ----------

  @Test
  fun `app binh thuong thi cho qua`() {
    assertEquals(Allow(Reason.NOT_RESTRICTED, null), decide(input(rule = null)))
  }

  @Test
  fun `app bat buoc thi cho qua du chua du KPI`() {
    val study = AppRule("com.quiz", "OpenQuiz", AppRule.MANDATORY, true, null)
    assertEquals(Allow(Reason.NOT_RESTRICTED, null), decide(input(rule = study, studiedMin = 0)))
  }

  // ---------- Bước 5: khóa đến khi đủ KPI ----------

  @Test
  fun `chua du KPI thi khoa vi KPI`() {
    assertEquals(Block(Reason.KPI), decide(input(restricted(), studiedMin = 12)))
  }

  @Test
  fun `du KPI thi cho qua va hen kiem tra lai luc 00h00 ngay mai`() {
    assertEquals(Allow(Reason.OK, endOfDay), decide(input(restricted(), studiedMin = 30)))
  }

  @Test
  fun `thieu 1 giay van khoa`() {
    val i = input(restricted()).copy(studiedSec = 30 * 60 - 1L)
    assertEquals(Block(Reason.KPI), decide(i))
  }

  @Test
  fun `tat khoa den khi du KPI va khong co han muc thi luon cho qua, khong can kiem tra lai`() {
    assertEquals(Allow(Reason.OK, null), decide(input(restricted(kpi = false), studiedMin = 0)))
  }

  // ---------- Bước 6: hạn mức ----------

  @Test
  fun `dung het han muc thi khoa vi LIMIT`() {
    assertEquals(Block(Reason.LIMIT), decide(input(restricted(kpi = false, limitMin = 30), usedMin = 30)))
  }

  @Test
  fun `con han muc thi cho qua va hen kiem tra lai dung luc han muc het`() {
    // Đã dùng 18/30 phút → còn 12 phút → hẹn 20:12.
    val d = decide(input(restricted(kpi = false, limitMin = 30), usedMin = 18))
    assertEquals(Allow(Reason.OK, now + 12 * min), d)
  }

  @Test
  fun `vua du KPI vua con han muc thi hen kiem tra o moc som hon`() {
    val d = decide(input(restricted(kpi = true, limitMin = 30), studiedMin = 40, usedMin = 25))
    assertEquals(Allow(Reason.OK, now + 5 * min), d)
  }

  @Test
  fun `han muc het sau nua dem thi hen kiem tra luc nua dem`() {
    // 20:00, đã dùng 0/300 phút → hạn mức hết lúc 01:00 ngày mai, nhưng 00:00 đến trước.
    val d = decide(input(restricted(kpi = true, limitMin = 300), studiedMin = 40, usedMin = 0))
    assertEquals(Allow(Reason.OK, endOfDay), d)
  }

  @Test
  fun `chua du KPI va het han muc thi bao ly do KPI (buoc 5 truoc buoc 6)`() {
    val d = decide(input(restricted(kpi = true, limitMin = 30), studiedMin = 5, usedMin = 30))
    assertEquals(Block(Reason.KPI), d)
  }

  @Test
  fun `khong biet da dung bao lau (chua co quyen) thi khong khoa vi LIMIT`() {
    val d = decide(input(restricted(kpi = false, limitMin = 30), usedMin = null))
    assertEquals(Allow(Reason.OK, null), d)
  }

  // ---------- Bước 4: mở khẩn cấp ----------

  @Test
  fun `dang mo khan cap thi cho qua du chua du KPI, hen kiem tra luc het han`() {
    val until = now + 5 * min
    val d = decide(input(restricted(limitMin = 30), studiedMin = 0, usedMin = 30, emergencyUntil = until))
    assertEquals(Allow(Reason.EMERGENCY, until), d)
  }

  @Test
  fun `phien khan cap da het han thi xet nhu binh thuong`() {
    val d = decide(input(restricted(), studiedMin = 0, emergencyUntil = now))
    assertEquals(Block(Reason.KPI), d)
  }

  // ---------- Hàm phụ ----------

  @Test
  fun `so phut con thieu lam tron len`() {
    assertEquals(18, LockDecider.missingMin(studiedSec = 12 * 60L, targetMin = 30))
    assertEquals(1, LockDecider.missingMin(studiedSec = 30 * 60L - 30, targetMin = 30))
    assertEquals(0, LockDecider.missingMin(studiedSec = 40 * 60L, targetMin = 30))
  }

  @Test
  fun `cau mo ta ghi vao nhat ky gac cong`() {
    val kpi = input(restricted(), studiedMin = 12)
    assertEquals("KPI: đã học 12/30 phút", LockDecider.describe(decide(kpi), kpi, vn))

    val limit = input(restricted(kpi = false, limitMin = 30), usedMin = 31)
    assertEquals("LIMIT: đã dùng 31/30 phút", LockDecider.describe(decide(limit), limit, vn))

    val ok = input(restricted(kpi = true, limitMin = 30), studiedMin = 35, usedMin = 4)
    assertEquals("đủ KPI, đã học 35/30 phút · đã dùng 4/30 phút", LockDecider.describe(decide(ok), ok, vn))

    val emergency = input(restricted(), emergencyUntil = now + 5 * min)
    assertEquals("EMERGENCY: mở khẩn cấp đến 20:05", LockDecider.describe(decide(emergency), emergency, vn))
  }
}
