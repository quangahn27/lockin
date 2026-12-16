package expo.modules.lockincore

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.TimeZone

/** Unit test cho LocalDates: ngày theo giờ địa phương. */
class LocalDatesTest {

  private val vn = TimeZone.getTimeZone("Asia/Ho_Chi_Minh")
  private val day16StartVn = 1_797_354_000_000L // 2026-12-16 00:00:00 giờ Việt Nam
  private val dayMs = 24 * 60 * 60 * 1000L

  @Test
  fun `moc 00h00 va ngay theo gio Viet Nam`() {
    assertEquals(day16StartVn, LocalDates.startMs("2026-12-16", vn))
    assertEquals("2026-12-16", LocalDates.dateOf(day16StartVn, vn))              // đúng 00:00
    assertEquals("2026-12-16", LocalDates.dateOf(day16StartVn + dayMs - 1, vn))  // 23:59:59.999
    assertEquals("2026-12-17", LocalDates.dateOf(day16StartVn + dayMs, vn))      // 00:00 hôm sau
    assertEquals("2026-12-15", LocalDates.dateOf(day16StartVn - 1, vn))          // 23:59:59.999 hôm trước
    assertEquals(day16StartVn, LocalDates.startOfDayMs(day16StartVn + 8 * 3_600_000L, vn))
    assertEquals(dayMs, LocalDates.endMs("2026-12-16", vn) - LocalDates.startMs("2026-12-16", vn))
  }

  @Test
  fun `ngay hom sau qua cuoi thang, cuoi nam, nam nhuan`() {
    assertEquals("2026-12-17", LocalDates.next("2026-12-16"))
    assertEquals("2027-01-01", LocalDates.next("2026-12-31"))
    assertEquals("2026-05-01", LocalDates.next("2026-04-30"))
    assertEquals("2028-02-29", LocalDates.next("2028-02-28")) // 2028 là năm nhuận
    assertEquals("2027-03-01", LocalDates.next("2027-02-28"))
  }

  @Test
  fun `kiem tra chuoi ngay hop le`() {
    assertTrue(LocalDates.isValid("2026-12-16"))
    assertFalse(LocalDates.isValid("2026-02-30"))
    assertFalse(LocalDates.isValid("2026-13-01"))
    assertFalse(LocalDates.isValid("2026-1-1"))
    assertFalse(LocalDates.isValid("16/12/2026"))
  }

  @Test
  fun `may dat ngon ngu Thai van ra nam duong lich`() {
    // Calendar.getInstance() với tiếng Thái trả về lịch Phật giáo (năm 2569). LocalDates không bị.
    val saved = Locale.getDefault()
    try {
      Locale.setDefault(Locale("th", "TH"))
      assertEquals("2026-12-16", LocalDates.dateOf(day16StartVn, vn))
      assertEquals("2027-01-01", LocalDates.next("2026-12-31"))
    } finally {
      Locale.setDefault(saved)
    }
  }
}
