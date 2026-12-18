package expo.modules.lockincore

/**
 * Các kiểu dữ liệu dùng chung (khớp với DESIGN mục 7 bên phía TypeScript).
 * DayRow nằm ở DayLedger.kt vì nó gắn với luật chốt sổ.
 */

/** Quy tắc của một app (bảng app_rule). App "Bình thường" thì không có dòng nào. */
data class AppRule(
  val packageName: String,
  val label: String,
  val type: String,            // MANDATORY hoặc RESTRICTED
  val lockUntilKpi: Boolean,   // chỉ dùng cho RESTRICTED: khóa đến khi đủ mục tiêu ngày
  val dailyLimitMin: Int?,     // chỉ dùng cho RESTRICTED: hạn mức phút mỗi ngày, null = không giới hạn
) {
  companion object {
    const val MANDATORY = "MANDATORY"
    const val RESTRICTED = "RESTRICTED"
  }
}

/** Cài đặt của app (bảng setting). Giá trị mặc định theo DESIGN mục 6. */
data class AppSettings(
  val baseTargetMin: Int,
  val debtMode: Boolean,
  val reminderTimes: List<String>,
  val emergencyPerDay: Int,
  val emergencyMinutes: Int,
  val commitmentText: String,
  /** null = dùng app bắt buộc đầu tiên. */
  val primaryStudyApp: String?,
  /**
   * Giờ bắt đầu khóa "HH:MM" (DESIGN 5.11, bản 6). Từ 00:00 đến trước giờ này, app bị giới hạn mở tự do
   * và thời gian dùng không tính vào hạn mức. "00:00" = không có giờ tự do.
   */
  val lockStartTime: String,
) {
  companion object {
    val DEFAULT = AppSettings(
      baseTargetMin = 20,
      debtMode = true,
      reminderTimes = listOf("20:00", "21:30", "22:30"),
      emergencyPerDay = 2,
      emergencyMinutes = 5,
      commitmentText = "Tôi học xong rồi mới giải trí.",
      primaryStudyApp = null,
      lockStartTime = "09:00",
    )
  }
}
