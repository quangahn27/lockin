package expo.modules.lockincore

import expo.modules.lockincore.BootPolicy.Action
import org.junit.Assert.assertEquals
import org.junit.Test

class BootPolicyTest {

  @Test
  fun tinHieuSom_chuaMoKhoa_coAppGioiHan_batGacCongCho() {
    assertEquals(Action.START_BEFORE_UNLOCK, BootPolicy.onSignal(isLockedBoot = true, unlocked = false, gatekeeperWanted = true))
  }

  @Test
  fun tinHieuSom_chuaMoKhoa_khongCoAppGioiHan_boQua() {
    assertEquals(Action.IGNORE, BootPolicy.onSignal(isLockedBoot = true, unlocked = false, gatekeeperWanted = false))
  }

  @Test
  fun tinHieuSom_mayKhongDatPin_daMoKhoa_lamNhuCu() {
    assertEquals(Action.NORMAL, BootPolicy.onSignal(isLockedBoot = true, unlocked = true, gatekeeperWanted = true))
    assertEquals(Action.NORMAL, BootPolicy.onSignal(isLockedBoot = true, unlocked = true, gatekeeperWanted = false))
  }

  @Test
  fun tinHieuKhac_daMoKhoa_lamNhuCu() {
    assertEquals(Action.NORMAL, BootPolicy.onSignal(isLockedBoot = false, unlocked = true, gatekeeperWanted = false))
  }

  @Test
  fun tinHieuKhac_chuaMoKhoa_boQua_viCanSo() {
    // Ví dụ đổi giờ (TIME_SET) lúc máy còn ở màn hình khóa: chưa đọc được Sổ nên không hẹn báo thức được.
    assertEquals(Action.IGNORE, BootPolicy.onSignal(isLockedBoot = false, unlocked = false, gatekeeperWanted = true))
  }
}
