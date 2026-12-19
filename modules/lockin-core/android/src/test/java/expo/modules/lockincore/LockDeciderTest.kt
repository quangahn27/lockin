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
 * Bối cảnh chung: "bây giờ" là 16/12/2026 20:00 giờ Việt Nam, mục tiêu ngày 30 phút,
 * giờ bắt đầu khóa 09:00 (DESIGN 5.11, mặc định từ bản 6).
 */
class LockDeciderTest {

  private val vn = TimeZone.getTimeZone("Asia/Ho_Chi_Minh")
  private val min = 60_000L
  private val midnight16 = 1797354000000L          // 16/12/2026 00:00 (+07)
  private val now = midnight16 + 20 * 60 * min      // 20:00
  private val endOfDay = midnight16 + 24 * 60 * min // 17/12 00:00
  private val lockStart = midnight16 + 9 * 60 * min  // 16/12 09:00
  private val nextLockStart = endOfDay + 9 * 60 * min // 17/12 09:00

  private fun restricted(kpi: Boolean = true, limitMin: Int? = null) =
    AppRule("com.google.android.youtube", "YouTube", AppRule.RESTRICTED, kpi, limitMin)

  private fun input(
    rule: AppRule?,
    studiedMin: Long = 0,
    targetMin: Int = 30,
    usedMin: Long? = 0,
    emergencyUntil: Long? = null,
    at: Long = now,
  ) = LockDecider.Input(
    rule = rule,
    nowMs = at,
    emergencyUntilMs = emergencyUntil,
    studiedSec = studiedMin * 60,
    targetMin = targetMin,
    usedMs = usedMin?.let { it * min },
    endOfDayMs = endOfDay,
    lockStartMs = lockStart,
    nextLockStartMs = nextLockStart,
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
  fun `du KPI thi cho qua va hen kiem tra lai luc gio bat dau khoa ngay mai`() {
    // Bản 5 hẹn 00:00. Bản 6: 00:00 → 09:00 là giờ tự do, nên kiểm tra lại lúc 09:00 sáng mai.
    assertEquals(Allow(Reason.OK, nextLockStart), decide(input(restricted(), studiedMin = 30)))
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
  fun `han muc het sau nua dem thi bo moc do, chi hen luc gio bat dau khoa ngay mai`() {
    // 20:00, đã dùng 0/300 phút → hạn mức hết lúc 01:00 ngày mai. Nhưng qua 00:00 số phút đã dùng về 0,
    // nên mốc 01:00 vô nghĩa; chỉ còn mốc KPI là 09:00 sáng mai.
    val d = decide(input(restricted(kpi = true, limitMin = 300), studiedMin = 40, usedMin = 0))
    assertEquals(Allow(Reason.OK, nextLockStart), d)
  }

  @Test
  fun `chi co han muc, het sau nua dem thi khong can hen kiem tra lai`() {
    val d = decide(input(restricted(kpi = false, limitMin = 300), usedMin = 0))
    assertEquals(Allow(Reason.OK, null), d)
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

  // ---------- Bước 3b: giờ bắt đầu khóa (DESIGN 5.11, bản 6) ----------

  @Test
  fun `truoc gio bat dau khoa thi cho qua du chua hoc, hen kiem tra dung gio bat dau khoa`() {
    val at8 = midnight16 + 8 * 60 * min
    assertEquals(Allow(Reason.BEFORE_LOCK_START, lockStart), decide(input(restricted(), studiedMin = 0, at = at8)))
  }

  @Test
  fun `thuc khuya qua 00h00 cung la gio tu do`() {
    val at0030 = midnight16 + 30 * min
    assertEquals(Allow(Reason.BEFORE_LOCK_START, lockStart), decide(input(restricted(), at = at0030)))
  }

  @Test
  fun `truoc gio bat dau khoa thi han muc cung khong khoa`() {
    val at8 = midnight16 + 8 * 60 * min
    val d = decide(input(restricted(kpi = false, limitMin = 30), usedMin = 90, at = at8))
    assertEquals(Allow(Reason.BEFORE_LOCK_START, lockStart), d)
  }

  @Test
  fun `dung gio bat dau khoa ma chua du KPI thi khoa`() {
    assertEquals(Block(Reason.KPI), decide(input(restricted(), studiedMin = 10, at = lockStart)))
  }

  @Test
  fun `gio bat dau khoa 00h00 thi giong ban 5, du KPI hen kiem tra luc nua dem`() {
    val i = input(restricted(), studiedMin = 30).copy(lockStartMs = midnight16, nextLockStartMs = endOfDay)
    assertEquals(Allow(Reason.OK, endOfDay), decide(i))
    val early = input(restricted(), studiedMin = 0, at = midnight16 + 30 * min).copy(lockStartMs = midnight16, nextLockStartMs = endOfDay)
    assertEquals(Block(Reason.KPI), decide(early))
  }

  @Test
  fun `tinh gio bat dau khoa hom nay va ngay mai`() {
    assertEquals(lockStart to nextLockStart, LockDecider.lockStarts(now, "09:00", vn))
    assertEquals(midnight16 to endOfDay, LockDecider.lockStarts(now, "00:00", vn))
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

    val early = input(restricted(), at = midnight16 + 7 * 60 * min)
    assertEquals("trước 09:00: chưa khóa", LockDecider.describe(decide(early), early, vn))
  }

  // ---------- watchPlan (bản 8): lúc nào gác cổng phải theo dõi ----------

  private val study = AppRule("com.quiz", "OpenQuiz", AppRule.MANDATORY, true, null)

  private fun plan(rules: List<AppRule>, met: Boolean = false, at: Long = now) =
    LockDecider.watchPlan(rules, met, at, lockStart, nextLockStart)

  @Test
  fun `khong co app bi gioi han thi gac cong tu tat`() {
    assertEquals(LockDecider.Watch.Never, plan(emptyList()))
    assertEquals(LockDecider.Watch.Never, plan(listOf(study)))
  }

  @Test
  fun `truoc gio bat dau khoa thi ngu toi gio do`() {
    val at = midnight16 + 7 * 60 * min // 07:00
    assertEquals(LockDecider.Watch.At(lockStart), plan(listOf(restricted()), at = at))
    assertEquals(LockDecider.Watch.At(lockStart), plan(listOf(restricted(limitMin = 30)), at = at))
  }

  @Test
  fun `chua du muc tieu thi theo doi`() {
    assertEquals(LockDecider.Watch.Now, plan(listOf(study, restricted()), met = false))
  }

  @Test
  fun `du muc tieu va khong co han muc thi ngu toi gio bat dau khoa ngay mai`() {
    assertEquals(LockDecider.Watch.At(nextLockStart), plan(listOf(study, restricted()), met = true))
  }

  @Test
  fun `co han muc thi luon theo doi ke ca khi du muc tieu`() {
    assertEquals(LockDecider.Watch.Now, plan(listOf(restricted(kpi = false, limitMin = 30)), met = true))
    assertEquals(LockDecider.Watch.Now, plan(listOf(restricted(), restricted(kpi = false, limitMin = 30)), met = true))
  }

  @Test
  fun `app gioi han khong bat dieu kien nao thi khong can theo doi`() {
    // Giới hạn nhưng tắt "khóa đến khi đủ mục tiêu" và không có hạn mức: không bao giờ bị khóa.
    assertEquals(LockDecider.Watch.At(nextLockStart), plan(listOf(restricted(kpi = false)), met = false))
  }
}
