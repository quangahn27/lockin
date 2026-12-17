package expo.modules.lockincore

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit test cho BackupPolicy: file sao lưu nào được nhập, file nào bị từ chối (DESIGN 7: importData). */
class BackupPolicyTest {

  private fun day(date: String, closed: Boolean = true, base: Int = 20, target: Int = 20, sec: Long = 1500, used: Int = 0) =
    DayRow(date, baseMin = base, targetMin = target, studiedSec = sec, emergencyUsed = used, closed = closed)

  private fun rejects(days: List<DayRow>, messagePart: String) {
    val e = assertThrows(IllegalArgumentException::class.java) { BackupPolicy.checkDays(days) }
    assertTrue("Thông báo lỗi '${e.message}' phải nhắc tới '$messagePart'", e.message!!.contains(messagePart))
  }

  // ----- Phiên bản -----

  @Test fun cung_phien_ban_thi_nhap_duoc() {
    BackupPolicy.checkSchema(fileVersion = 1, appVersion = 1)
  }

  @Test fun file_tu_ban_moi_hon_bi_tu_choi() {
    val e = assertThrows(IllegalArgumentException::class.java) { BackupPolicy.checkSchema(2, 1) }
    assertTrue(e.message!!.contains("mới hơn"))
  }

  @Test fun phien_ban_0_bi_tu_choi() {
    assertThrows(IllegalArgumentException::class.java) { BackupPolicy.checkSchema(0, 1) }
  }

  // ----- Sổ ngày hợp lệ -----

  @Test fun so_hop_le_duoc_xep_theo_ngay() {
    val out = BackupPolicy.checkDays(
      listOf(day("2026-12-16"), day("2026-12-14"), day("2026-12-17", closed = false), day("2026-12-15")),
    )
    assertEquals(listOf("2026-12-14", "2026-12-15", "2026-12-16", "2026-12-17"), out.map { it.date })
  }

  @Test fun so_trong_van_hop_le() {
    assertEquals(emptyList<DayRow>(), BackupPolicy.checkDays(emptyList()))
  }

  @Test fun tat_ca_da_chot_van_hop_le() {
    // Xuất file xong rồi mới qua ngày: dòng mới nhất cũng đã chốt. Lần mở tới LockIn tự chốt tiếp.
    BackupPolicy.checkDays(listOf(day("2026-12-15"), day("2026-12-16")))
  }

  @Test fun co_no_cong_don_van_hop_le() {
    BackupPolicy.checkDays(listOf(day("2026-12-15", target = 136, sec = 0), day("2026-12-16", closed = false, target = 156)))
  }

  // ----- Sổ ngày bị từ chối -----

  @Test fun trung_ngay_bi_tu_choi() = rejects(listOf(day("2026-12-15"), day("2026-12-15")), "trùng")

  @Test fun ngay_sai_dang_bi_tu_choi() = rejects(listOf(day("2026-13-01")), "YYYY-MM-DD")

  @Test fun ngay_cu_chua_chot_bi_tu_choi() =
    rejects(listOf(day("2026-12-15", closed = false), day("2026-12-16", closed = false)), "chưa chốt")

  @Test fun muc_tieu_ngay_nho_hon_muc_tieu_goc_bi_tu_choi() =
    rejects(listOf(day("2026-12-15", base = 30, target = 20)), "không được nhỏ hơn")

  @Test fun muc_tieu_goc_0_bi_tu_choi() = rejects(listOf(day("2026-12-15", base = 0, target = 0)), "mục tiêu gốc")

  @Test fun so_giay_am_bi_tu_choi() = rejects(listOf(day("2026-12-15", sec = -1)), "số giây")

  @Test fun so_giay_qua_mot_ngay_bi_tu_choi() = rejects(listOf(day("2026-12-15", sec = 25 * 3600L + 1)), "số giây")

  @Test fun lan_mo_khan_cap_am_bi_tu_choi() = rejects(listOf(day("2026-12-15", used = -1)), "khẩn cấp")
}
