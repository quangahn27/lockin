package expo.modules.lockincore

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit test cho DayLedger: luật chốt sổ và nợ (DESIGN 5.3, 5.4).
 * Các test đầu tiên là ĐÚNG các ví dụ trong DESIGN, đây là tiêu chí nghiệm thu Phase 2.
 */
class DayLedgerTest {

  private val min = 60L

  /** Dòng chưa chốt. */
  private fun open(date: String, base: Int, target: Int, studiedMin: Long = 0) =
    DayRow(date, base, target, studiedMin * min, 0, closed = false)

  /** Gọi rollover với "Nhật ký Android" giả: map ngày → số giây (ngày không có trong map = Android hết dữ liệu). */
  private fun rollover(
    latest: DayRow?,
    today: String,
    base: Int = 20,
    debtMode: Boolean = true,
    android: Map<String, Long> = emptyMap(),
  ) = DayLedger.rollover(latest, today, base, debtMode) { android[it] }

  // ---------- Ví dụ trong DESIGN 5.3 ----------

  @Test
  fun `DESIGN 5_3 muc tieu 20 hoc 10 thi hom sau muc tieu 30, hoc 15 thi hom sau nua 35`() {
    // 15/12: mục tiêu 20, Android ghi học 10 phút.
    val day15 = open("2026-12-15", 20, 20)
    val r1 = rollover(day15, "2026-12-16", android = mapOf("2026-12-15" to 10 * min))
    assertEquals(
      listOf(
        DayRow("2026-12-15", 20, 20, 10 * min, 0, closed = true),
        DayRow("2026-12-16", 20, 30, 0, 0, closed = false),
      ),
      r1,
    )

    // 16/12: mục tiêu 30, học 15 phút → 17/12 = 20 + (30 − 15) = 35.
    val r2 = rollover(r1.last(), "2026-12-17", android = mapOf("2026-12-16" to 15 * min))
    assertEquals(35, r2.last().targetMin)
    assertEquals(15, r2.last().debtMin)
  }

  @Test
  fun `DESIGN 5_3 hoc du thi hom sau khong no`() {
    val day14 = open("2026-12-14", 20, 20)
    val r = rollover(day14, "2026-12-15", android = mapOf("2026-12-14" to 25 * min))
    assertEquals(20, r.last().targetMin)
    assertEquals(0, r.last().debtMin)
  }

  @Test
  fun `DESIGN 5_3 doi muc tieu goc giua ngay thi ap dung ngay, giu nguyen no`() {
    // 16/12: gốc 20 + nợ 10 = 30. Nâng gốc lên 30 → 30 + 10 = 40.
    val day16 = open("2026-12-16", 20, 30)
    val changed = DayLedger.withNewBase(day16, 30)
    assertEquals(30, changed.baseMin)
    assertEquals(40, changed.targetMin)
    assertEquals(10, changed.debtMin)
  }

  @Test(expected = IllegalArgumentException::class)
  fun `khong duoc doi muc tieu cua dong da chot`() {
    DayLedger.withNewBase(DayRow("2026-12-15", 20, 20, 600, 0, closed = true), 30)
  }

  @Test
  fun `DESIGN 5_4 tat may 3 ngay thi chot bu tung ngay, no cong don`() {
    // 15/12 học 10/20 phút, rồi máy tắt 16, 17, 18/12 (Android không có dữ liệu), bật lại 19/12.
    val day15 = open("2026-12-15", 20, 20)
    val r = rollover(day15, "2026-12-19", android = mapOf("2026-12-15" to 10 * min))
    assertEquals(
      listOf(
        DayRow("2026-12-15", 20, 20, 10 * min, 0, closed = true),
        DayRow("2026-12-16", 20, 30, 0, 0, closed = true), // 20 + (20 − 10)
        DayRow("2026-12-17", 20, 50, 0, 0, closed = true), // 20 + 30
        DayRow("2026-12-18", 20, 70, 0, 0, closed = true), // 20 + 50
        DayRow("2026-12-19", 20, 90, 0, 0, closed = false), // 20 + 70, hôm nay chưa chốt
      ),
      r,
    )
  }

  // ---------- Làm tròn, bật/tắt trả nợ ----------

  @Test
  fun `thieu 9 phut 30 giay thi no 10 phut`() {
    val day = DayRow("2026-12-15", 20, 20, 10 * min + 30, 0, closed = true) // học 10:30 / 20:00
    assertEquals(10, DayLedger.debtFrom(day))
  }

  @Test
  fun `thieu dung 0 giay thi khong no`() {
    assertEquals(0, DayLedger.debtFrom(DayRow("2026-12-15", 20, 20, 20 * min, 0, closed = true)))
  }

  @Test
  fun `tat che do tra no thi hom sau chi con muc tieu goc`() {
    val day15 = open("2026-12-15", 20, 20)
    val r = rollover(day15, "2026-12-16", debtMode = false, android = mapOf("2026-12-15" to 0L))
    assertEquals(20, r.last().targetMin)
  }

  @Test
  fun `bat tra no hom nay thi chi tinh no tu ngay mai`() {
    // Hôm nay đã có dòng: chốt sổ cùng ngày không thay đổi gì (mục tiêu hôm nay giữ nguyên).
    val today = open("2026-12-16", 20, 20)
    assertTrue(rollover(today, "2026-12-16", debtMode = true).isEmpty())
    // Sang ngày mai mới dùng chế độ trả nợ đang bật.
    val r = rollover(today, "2026-12-17", debtMode = true, android = mapOf("2026-12-16" to 5 * min))
    assertEquals(35, r.last().targetMin)
  }

  @Test
  fun `dong moi dung muc tieu goc hien tai`() {
    val day15 = open("2026-12-15", 20, 20)
    val r = rollover(day15, "2026-12-16", base = 30, android = mapOf("2026-12-15" to 20 * min))
    assertEquals(DayRow("2026-12-16", 30, 30, 0, 0, closed = false), r.last())
    assertEquals(20, r.first().baseMin) // dòng cũ giữ nguyên mục tiêu của chính nó
  }

  // ---------- Các trường hợp biên ----------

  @Test
  fun `so trong thi tao dong hom nay khong no`() {
    assertEquals(listOf(DayRow("2026-12-16", 20, 20, 0, 0, closed = false)), rollover(null, "2026-12-16"))
  }

  @Test
  fun `cung ngay thi khong co gi thay doi`() {
    assertTrue(rollover(open("2026-12-16", 20, 30, 7), "2026-12-16").isEmpty())
  }

  @Test
  fun `dong ho may bi lui thi khong chot va khong tao dong`() {
    assertTrue(rollover(open("2026-12-20", 20, 30), "2026-12-16").isEmpty())
  }

  @Test
  fun `Android het du lieu thi dung so giay da luu trong dong`() {
    val day = open("2026-12-01", 20, 20, studiedMin = 12)
    val r = rollover(day, "2026-12-02") // không có dữ liệu Android cho 01/12
    assertEquals(12 * min, r.first().studiedSec)
    assertTrue(r.first().closed)
    assertEquals(28, r.last().targetMin) // 20 + (20 − 12)
  }

  @Test
  fun `so lieu Android duoc uu tien hon so da luu`() {
    // Số đã lưu là bộ nhớ đệm cũ (ví dụ tính lúc 22:00); Android có số đầy đủ đến 24:00.
    val day = open("2026-12-15", 20, 20, studiedMin = 5)
    val r = rollover(day, "2026-12-16", android = mapOf("2026-12-15" to 18 * min))
    assertEquals(18 * min, r.first().studiedSec)
    assertEquals(22, r.last().targetMin)
  }

  @Test
  fun `dong moi nhat da chot nhung thieu dong ke tiep thi tao bu`() {
    val closed = DayRow("2026-12-15", 20, 20, 10 * min, 0, closed = true)
    assertEquals(listOf(DayRow("2026-12-16", 20, 30, 0, 0, closed = false)), rollover(closed, "2026-12-16"))
  }

  @Test
  fun `chot so qua nam moi`() {
    val r = rollover(open("2026-12-31", 20, 20), "2027-01-01", android = mapOf("2026-12-31" to 20 * min))
    assertEquals("2027-01-01", r.last().date)
    assertFalse(r.last().closed)
  }

  @Test
  fun `ngay dat khi so giay bang dung muc tieu`() {
    assertTrue(DayRow("2026-12-16", 20, 30, 30 * min, 0, closed = false).met)
    assertFalse(DayRow("2026-12-16", 20, 30, 30 * min - 1, 0, closed = false).met)
  }
}
