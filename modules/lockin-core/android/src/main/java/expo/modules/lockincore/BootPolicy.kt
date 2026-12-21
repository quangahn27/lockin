package expo.modules.lockincore

/**
 * BootPolicy (lớp THUẦN, có unit test): nhận một tín hiệu hệ thống thì BootReceiver phải làm gì
 * (DESIGN 5.5, bản 9, quyết định #34).
 *
 * Vì sao cần: Android báo "máy đã khởi động xong" (BOOT_COMPLETED) lần lượt cho mọi app, có máy mất
 * hơn 2 phút. Trên S24 (21/12/2026) LockIn tới lượt sau ~24 giây, trong lúc đó TikTok mở tự do.
 * Android có một tín hiệu sớm hơn: LOCKED_BOOT_COMPLETED, gửi ngay khi máy hiện màn hình khóa (trước
 * khi người dùng nhập mã PIN), và chỉ cho rất ít app nên tới gần như tức thì.
 *
 * Khó khăn: trước khi nhập PIN, Android còn KHÓA vùng dữ liệu chính của app (Sổ SQLite nằm ở đó) và
 * chưa cho đọc Nhật ký Android. Nên lúc đó chỉ làm được một việc: bật gác cổng ở chế độ "đợi mở khóa
 * máy" (hiện thông báo, không đọc Sổ). Mở khóa xong là gác cổng làm việc ngay.
 */
object BootPolicy {

  /** Việc cần làm khi nhận một tín hiệu. */
  enum class Action {
    /** Như cũ: hẹn lại báo thức và bật gác cổng (cần Sổ, nên chỉ khi máy đã mở khóa). */
    NORMAL,

    /** Máy chưa mở khóa: bật gác cổng ở chế độ đợi mở khóa, KHÔNG đụng tới Sổ. */
    START_BEFORE_UNLOCK,

    /** Không làm gì. */
    IGNORE,
  }

  /**
   * @param isLockedBoot tín hiệu là LOCKED_BOOT_COMPLETED (tín hiệu sớm, có thể tới trước khi mở khóa)
   * @param unlocked máy đã mở khóa lần đầu sau khi khởi động (vùng dữ liệu chính đã dùng được)
   * @param gatekeeperWanted lần trước gác cổng có việc (có app Giới hạn). Lưu ở vùng dữ liệu đọc được cả
   *   trước khi mở khóa, vì lúc đó chưa đọc được Sổ để biết.
   */
  fun onSignal(isLockedBoot: Boolean, unlocked: Boolean, gatekeeperWanted: Boolean): Action = when {
    // Máy không đặt mã PIN: Android mở khóa ngay, cứ làm như cũ cho sớm (khỏi đợi BOOT_COMPLETED).
    unlocked -> Action.NORMAL
    // Chưa mở khóa: chỉ tín hiệu sớm mới được bật gác cổng, và chỉ khi gác cổng có việc. Không có app
    // Giới hạn thì thôi, khỏi hiện thông báo vô ích.
    isLockedBoot && gatekeeperWanted -> Action.START_BEFORE_UNLOCK
    // Các tín hiệu khác (đổi giờ lúc máy còn ở màn hình khóa...) cần Sổ: bỏ qua, BOOT_COMPLETED sau khi
    // mở khóa sẽ hẹn lại báo thức như thường.
    else -> Action.IGNORE
  }
}
