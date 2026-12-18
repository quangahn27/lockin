package expo.modules.lockincore

import expo.modules.lockincore.ChangePolicy.Decision
import expo.modules.lockincore.ChangePolicy.Snapshot
import expo.modules.lockincore.ChangePolicy.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit test cho ChangePolicy: chưa đủ mục tiêu thì không được nới luật (DESIGN 5.12, quyết định #31).
 *
 * Bối cảnh chung: "bây giờ" là 18/12/2026 10:00, TikTok đang là app Giới hạn (khóa đến khi đủ mục tiêu),
 * OpenQuiz là app Bắt buộc, cài đặt mặc định (mục tiêu 20 phút, trả nợ bật, 2 lượt × 5 phút, khóa từ 09:00).
 */
class ChangePolicyTest {

  private val min = 60_000L
  private val now = 1797526800000L + 10 * 60 * min // 18/12/2026 10:00 (+07)

  private val tiktok = AppRule("com.ss.android.ugc.trill", "TikTok", AppRule.RESTRICTED, true, null)
  private val study = AppRule("com.openquiz", "OpenQuiz", AppRule.MANDATORY, true, null)
  private val chrome = AppRule("com.android.chrome", "Chrome", AppRule.RESTRICTED, false, 30)

  private val base = State(AppSettings.DEFAULT, listOf(study, tiktok))

  private fun withRules(vararg rules: AppRule) = State(AppSettings.DEFAULT, rules.toList())
  private fun withSettings(s: AppSettings, from: State = base) = from.copy(settings = s)

  private fun decide(
    current: State,
    proposed: State,
    met: Boolean = false,
    snapshot: Snapshot? = null,
    at: Long = now,
  ) = ChangePolicy.decide(current, proposed, met, missingMin = 12, snapshot = snapshot, nowMs = at)

  private fun assertRefused(d: Decision, contains: String) {
    assertTrue("phải bị từ chối, nhưng nhận $d", d is Decision.Refused)
    val msg = (d as Decision.Refused).message
    assertTrue("câu báo '$msg' phải chứa '$contains'", msg.contains(contains))
  }

  private fun assertAllowed(d: Decision): Snapshot? {
    assertTrue("phải được phép, nhưng nhận $d", d is Decision.Allowed)
    return (d as Decision.Allowed).snapshot
  }

  // ---------- Quy tắc app ----------

  @Test
  fun `chua du muc tieu thi khong doi duoc TikTok ve Thuong`() {
    val d = decide(base, withRules(study))
    assertRefused(d, "bỏ giới hạn TikTok")
    assertEquals(
      "Chưa đủ mục tiêu hôm nay (còn thiếu 12 phút): chưa thể bỏ giới hạn TikTok. Học đủ rồi mới nới luật được.",
      (d as Decision.Refused).message,
    )
  }

  @Test
  fun `du muc tieu thi doi TikTok ve Thuong duoc, khong nho gi`() {
    assertNull(assertAllowed(decide(base, withRules(study), met = true)))
  }

  @Test
  fun `doi TikTok tu Gioi han sang Bat buoc la noi luat`() {
    val d = decide(base, withRules(study, tiktok.copy(type = AppRule.MANDATORY)))
    assertRefused(d, "đặt TikTok là app Bắt buộc")
  }

  @Test
  fun `them app hoc moi la noi luat, bo app hoc thi duoc`() {
    assertRefused(decide(withRules(tiktok), base), "đặt OpenQuiz là app Bắt buộc")
    assertAllowed(decide(base, withRules(tiktok)))
  }

  @Test
  fun `them app Gioi han luc nao cung duoc va nho trang thai truoc do`() {
    val proposed = withRules(study, tiktok, chrome)
    val snap = assertAllowed(decide(base, proposed))
    assertEquals(Snapshot(base, now), snap)
  }

  @Test
  fun `tat khoa den khi du muc tieu la noi luat, bat len thi duoc`() {
    assertRefused(decide(base, withRules(study, tiktok.copy(lockUntilKpi = false))), "tắt khóa đến khi đủ mục tiêu của TikTok")
    val chromeNoKpi = withRules(chrome)
    assertAllowed(decide(chromeNoKpi, withRules(chrome.copy(lockUntilKpi = true))))
  }

  @Test
  fun `tang hoac bo han muc la noi luat, giam hoac dat han muc moi thi duoc`() {
    val current = withRules(chrome)
    assertRefused(decide(current, withRules(chrome.copy(dailyLimitMin = 60))), "tăng hạn mức của Chrome")
    assertRefused(decide(current, withRules(chrome.copy(dailyLimitMin = null))), "bỏ hạn mức của Chrome")
    assertAllowed(decide(current, withRules(chrome.copy(dailyLimitMin = 15))))
    assertAllowed(decide(base, withRules(study, tiktok.copy(dailyLimitMin = 30))))
  }

  // ---------- Cài đặt ----------

  @Test
  fun `ha muc tieu goc la noi luat, nang len thi duoc`() {
    assertRefused(decide(base, withSettings(AppSettings.DEFAULT.copy(baseTargetMin = 10))), "hạ mục tiêu gốc từ 20 xuống 10 phút")
    assertAllowed(decide(base, withSettings(AppSettings.DEFAULT.copy(baseTargetMin = 30))))
  }

  @Test
  fun `tat tra no la noi luat, bat lai thi duoc`() {
    assertRefused(decide(base, withSettings(AppSettings.DEFAULT.copy(debtMode = false))), "tắt chế độ trả nợ")
    val off = withSettings(AppSettings.DEFAULT.copy(debtMode = false))
    assertAllowed(decide(off, base))
  }

  @Test
  fun `tang luot hoac phut mo khan cap la noi luat, giam thi duoc`() {
    val one = withSettings(AppSettings.DEFAULT.copy(emergencyPerDay = 1))
    assertRefused(decide(one, base), "tăng số lượt mở khẩn cấp")
    assertAllowed(decide(base, one))
    val three = withSettings(AppSettings.DEFAULT.copy(emergencyMinutes = 3))
    assertRefused(decide(three, base), "tăng thời gian mở khẩn cấp")
  }

  @Test
  fun `doi cau cam ket theo huong nao cung la noi luat`() {
    assertRefused(decide(base, withSettings(AppSettings.DEFAULT.copy(commitmentText = "a"))), "đổi câu cam kết")
    val longer = AppSettings.DEFAULT.copy(commitmentText = AppSettings.DEFAULT.commitmentText + " Thật đấy.")
    assertRefused(decide(base, withSettings(longer)), "đổi câu cam kết")
  }

  @Test
  fun `doi gio bat dau khoa muon hon la noi luat, som hon thi duoc`() {
    assertRefused(decide(base, withSettings(AppSettings.DEFAULT.copy(lockStartTime = "10:30"))), "dời giờ bắt đầu khóa từ 09:00 sang 10:30")
    assertAllowed(decide(base, withSettings(AppSettings.DEFAULT.copy(lockStartTime = "08:00"))))
    assertAllowed(decide(base, withSettings(AppSettings.DEFAULT.copy(lockStartTime = "00:00"))))
  }

  @Test
  fun `gio nhac va app hoc chinh la thay doi trung tinh, khong nho gi`() {
    val neutral = AppSettings.DEFAULT.copy(reminderTimes = listOf("21:00"), primaryStudyApp = "com.openquiz")
    assertNull(assertAllowed(decide(base, withSettings(neutral))))
  }

  @Test
  fun `ghi lai y het trang thai cu thi duoc`() {
    assertNull(assertAllowed(decide(base, base)))
  }

  // ---------- Hoàn tác trong 10 phút ----------

  @Test
  fun `go nham muc tieu 200 thi ha lai 20 trong 10 phut duoc`() {
    val typo = withSettings(AppSettings.DEFAULT.copy(baseTargetMin = 200))
    val snap = assertAllowed(decide(base, typo))
    assertEquals(Snapshot(base, now), snap)

    // 3 phút sau, hạ về 20: là hoàn tác nên được, dù chưa đủ mục tiêu.
    val back = assertAllowed(decide(typo, base, snapshot = snap, at = now + 3 * min))
    // Không còn siết gì so với trạng thái đã nhớ: vẫn giữ trạng thái đã nhớ (không kéo dài 10 phút).
    assertEquals(snap, back)
  }

  @Test
  fun `hoan tac khong duoc long hon trang thai truoc lan siet`() {
    val typo = withSettings(AppSettings.DEFAULT.copy(baseTargetMin = 200))
    val snap = Snapshot(base, now)
    assertRefused(
      decide(typo, withSettings(AppSettings.DEFAULT.copy(baseTargetMin = 10)), snapshot = snap, at = now + 3 * min),
      "hạ mục tiêu gốc từ 200 xuống 10 phút",
    )
  }

  @Test
  fun `hoan tac mot phan cung duoc`() {
    val typo = withSettings(AppSettings.DEFAULT.copy(baseTargetMin = 200))
    val snap = Snapshot(base, now)
    // 200 → 25: vẫn chặt hơn 20 ban đầu nên được.
    assertAllowed(decide(typo, withSettings(AppSettings.DEFAULT.copy(baseTargetMin = 25)), snapshot = snap, at = now + 5 * min))
  }

  @Test
  fun `them nham app Gioi han thi bo ra trong 10 phut duoc, qua 10 phut thi khong`() {
    val added = withRules(study, tiktok, chrome)
    val snap = assertAllowed(decide(base, added))
    assertAllowed(decide(added, base, snapshot = snap, at = now + 10 * min))
    assertRefused(decide(added, base, snapshot = snap, at = now + 11 * min), "bỏ giới hạn Chrome")
  }

  @Test
  fun `siet lien tiep thi nho trang thai truoc lan siet dau, 10 phut tinh tu lan siet cuoi`() {
    val s1 = withSettings(AppSettings.DEFAULT.copy(baseTargetMin = 200))
    val snap1 = assertAllowed(decide(base, s1))

    // 8 phút sau siết tiếp: thêm Chrome là app Giới hạn.
    val s2 = s1.copy(rules = listOf(study, tiktok, chrome))
    val snap2 = assertAllowed(decide(s1, s2, snapshot = snap1, at = now + 8 * min))
    assertEquals(Snapshot(base, now + 8 * min), snap2)

    // 15 phút sau lần đầu (7 phút sau lần cuối): đưa mọi thứ về như ban đầu vẫn được.
    assertAllowed(decide(s2, base, snapshot = snap2, at = now + 15 * min))
  }

  @Test
  fun `thay doi trung tinh giua chung khong cat quyen hoan tac`() {
    val typo = withSettings(AppSettings.DEFAULT.copy(baseTargetMin = 200))
    val snap = Snapshot(base, now)
    val neutral = typo.copy(settings = typo.settings.copy(reminderTimes = listOf("21:00")))
    assertEquals(snap, assertAllowed(decide(typo, neutral, snapshot = snap, at = now + 2 * min)))
  }

  @Test
  fun `noi luat that luc da du muc tieu thi cat quyen hoan tac`() {
    val typo = withSettings(AppSettings.DEFAULT.copy(baseTargetMin = 200))
    val snap = Snapshot(base, now)
    // Đã đủ mục tiêu, nới luật thật (bỏ giới hạn TikTok): không phải hoàn tác vì lỏng hơn trạng thái đã nhớ.
    val loosened = typo.copy(rules = listOf(study))
    assertNull(assertAllowed(decide(typo, loosened, met = true, snapshot = snap, at = now + 2 * min)))
  }

  @Test
  fun `trang thai da nho qua han thi khong con tac dung`() {
    val typo = withSettings(AppSettings.DEFAULT.copy(baseTargetMin = 200))
    val old = Snapshot(base, now - 30 * min)
    assertRefused(decide(typo, base, snapshot = old), "hạ mục tiêu gốc từ 200 xuống 20 phút")
  }

  // ---------- Nhập file sao lưu ----------

  @Test
  fun `nhap sao luu khi chua du muc tieu ma da co app Gioi han thi bi tu choi`() {
    val msg = ChangePolicy.importRefusal(hasRestricted = true, met = false, missingMin = 12)
    assertTrue(msg!!.contains("chưa thể nhập file sao lưu"))
  }

  @Test
  fun `nhap sao luu khi vua cai lai hoac da du muc tieu thi duoc`() {
    assertNull(ChangePolicy.importRefusal(hasRestricted = false, met = false, missingMin = 12))
    assertNull(ChangePolicy.importRefusal(hasRestricted = true, met = true, missingMin = 0))
  }
}
