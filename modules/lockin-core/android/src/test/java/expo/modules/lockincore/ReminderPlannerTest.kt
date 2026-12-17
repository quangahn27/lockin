package expo.modules.lockincore

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

/** Unit test cho ReminderPlanner: tìm mốc nhắc kế tiếp và quyết định có nhắc hay không (DESIGN 5.8). */
class ReminderPlannerTest {

  private val vn = TimeZone.getTimeZone("Asia/Ho_Chi_Minh")
  private val min = 60_000L
  private val hour = 60 * min
  private val day16 = LocalDates.startMs("2026-12-16", vn) // 16/12/2026 00:00 giờ Việt Nam
  private val day17 = LocalDates.startMs("2026-12-17", vn)
  private val times = listOf("20:00", "21:30", "22:30")

  private fun row(date: String = "2026-12-16", base: Int = 20, target: Int = 30, studiedSec: Long = 0) =
    DayRow(date, base, target, studiedSec, emergencyUsed = 0, closed = false)

  // ---------- nextAfter ----------

  @Test
  fun `buoi sang thi moc ke tiep la 20h00 hom nay`() {
    val slot = ReminderPlanner.nextAfter(times, day16 + 9 * hour, vn)!!
    assertEquals("20:00", slot.time)
    assertEquals(day16 + 20 * hour, slot.atMs)
  }

  @Test
  fun `giua cac moc thi lay moc gan nhat phia sau`() {
    val slot = ReminderPlanner.nextAfter(times, day16 + 20 * hour + 5 * min, vn)!!
    assertEquals("21:30", slot.time)
    assertEquals(day16 + 21 * hour + 30 * min, slot.atMs)
  }

  @Test
  fun `dung bang moc thi khong hen lai chinh moc do`() {
    // Báo thức 20:00 vừa nổ đúng giờ: mốc kế tiếp phải là 21:30, không phải 20:00 lần nữa.
    val slot = ReminderPlanner.nextAfter(times, day16 + 20 * hour, vn)!!
    assertEquals("21:30", slot.time)
  }

  @Test
  fun `qua moc cuoi thi hen 20h00 ngay mai`() {
    val slot = ReminderPlanner.nextAfter(times, day16 + 23 * hour, vn)!!
    assertEquals("20:00", slot.time)
    assertEquals(day17 + 20 * hour, slot.atMs)
  }

  @Test
  fun `danh sach khong theo thu tu va co gio sai thi van dung`() {
    val slot = ReminderPlanner.nextAfter(listOf("22:30", "abc", "25:00", "07:15"), day16 + 8 * hour, vn)!!
    assertEquals("22:30", slot.time)
    val early = ReminderPlanner.nextAfter(listOf("22:30", "07:15"), day16 + 23 * hour, vn)!!
    assertEquals("07:15", early.time)
    assertEquals(day17 + 7 * hour + 15 * min, early.atMs)
  }

  @Test
  fun `khong co gio nhac thi khong hen gi`() {
    assertNull(ReminderPlanner.nextAfter(emptyList(), day16, vn))
    assertNull(ReminderPlanner.nextAfter(listOf("sai"), day16, vn))
  }

  @Test
  fun `moc 00h00 la dau ngay hom sau`() {
    val slot = ReminderPlanner.nextAfter(listOf("00:00"), day16 + 23 * hour, vn)!!
    assertEquals(day17, slot.atMs)
  }

  @Test
  fun `noi co gio mua he van dung gio dong ho`() {
    // Berlin chuyển sang giờ mùa hè ngày 29/03/2026: ngày đó chỉ dài 23 giờ.
    val berlin = TimeZone.getTimeZone("Europe/Berlin")
    val start = LocalDates.startMs("2026-03-29", berlin)
    val slot = ReminderPlanner.nextAfter(listOf("20:00"), start + hour, berlin)!!
    // 20:00 giờ đồng hồ = 19 giờ thật sau 00:00 (vì mất 1 giờ lúc 02:00).
    assertEquals(start + 19 * hour, slot.atMs)
    assertEquals("2026-03-29", LocalDates.dateOf(slot.atMs, berlin))
  }

  // ---------- decide ----------

  @Test
  fun `chua du thi nhac dung so phut con thieu kem phan no`() {
    // Mục tiêu 30 (gồm 10 nợ), đã học 18 phút → thiếu 12 phút (ví dụ ở DESIGN 5.8).
    val out = ReminderPlanner.decide("20:00", day16 + 20 * hour, day16 + 20 * hour, row(studiedSec = 18 * 60), vn)
    out as ReminderPlanner.Outcome.Send
    assertEquals(12, out.missingMin)
    assertEquals("Còn thiếu 12 phút học", out.title)
    assertEquals("Mục tiêu hôm nay 30 phút (gồm 10 phút nợ)", out.text)
    assertEquals("Mốc 20:00: còn thiếu 12 phút, học 18/30 phút", out.detail)
  }

  @Test
  fun `khong co no thi khong ghi phan no, giay le lam tron len`() {
    // Mục tiêu 20, học 9 phút 30 giây → thiếu 10 phút 30 giây → làm tròn lên 11 phút.
    val r = row(base = 20, target = 20, studiedSec = 9 * 60 + 30)
    val out = ReminderPlanner.decide("21:30", day16 + 21 * hour, day16 + 21 * hour + 10_000, r, vn)
    out as ReminderPlanner.Outcome.Send
    assertEquals(11, out.missingMin)
    assertEquals("Mục tiêu hôm nay 20 phút", out.text)
  }

  @Test
  fun `du muc tieu thi khong nhac`() {
    val out = ReminderPlanner.decide("20:00", day16 + 20 * hour, day16 + 20 * hour, row(studiedSec = 30 * 60), vn)
    out as ReminderPlanner.Outcome.Skip
    assertTrue(out.met)
    assertEquals("Mốc 20:00: đã đủ, học 30/30 phút", out.detail)
  }

  @Test
  fun `bao thuc tre sang ngay moi thi bo qua`() {
    // Hẹn 23:59 ngày 16, máy ngủ sâu nên tới 00:01 ngày 17 mới nổ.
    val scheduled = day16 + 23 * hour + 59 * min
    val out = ReminderPlanner.decide("23:59", scheduled, day17 + min, row(date = "2026-12-17"), vn)
    out as ReminderPlanner.Outcome.Skip
    assertEquals(false, out.met)
  }

  @Test
  fun `dong ho bi lui thi bo qua`() {
    // Sổ đã có dòng 17/12 nhưng đồng hồ máy đang ở 16/12.
    val out = ReminderPlanner.decide("20:00", day16 + 20 * hour, day16 + 20 * hour, row(date = "2026-12-17"), vn)
    out as ReminderPlanner.Outcome.Skip
    assertEquals(false, out.met)
  }
}
