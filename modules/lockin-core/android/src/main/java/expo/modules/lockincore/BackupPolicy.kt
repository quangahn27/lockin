package expo.modules.lockincore

/**
 * BackupPolicy: lớp THUẦN kiểm tra một bản sao lưu TRƯỚC khi nhập (DESIGN 7: importData).
 *
 * Vì sao phải kiểm kỹ: nhập dữ liệu là THAY TOÀN BỘ Sổ. Nếu file hỏng hay sửa tay sai (trùng ngày,
 * số âm, ngày cũ chưa chốt...) mà vẫn nhập, thì streak, nợ và lịch sử sẽ sai mãi về sau. Vì vậy chỉ
 * cần sai MỘT chỗ là từ chối cả file, không nhập gì, và báo rõ sai ở đâu.
 *
 * Phần đọc chữ JSON nằm ở LockinRepository (cần thư viện JSON của Android). Lớp này chỉ nhận dữ liệu
 * đã đọc xong, nên chạy được unit test trên máy Mac.
 */
object BackupPolicy {
  /** Dấu nhận biết file sao lưu của LockIn (để không nhập nhầm một file JSON khác). */
  const val FORMAT = "lockin-backup"

  /** Một ngày có tối đa 25 giờ (ngày đổi giờ mùa hè ở các nước có đổi giờ), tính ra giây. */
  private const val MAX_DAY_SEC = 25 * 3600L

  /**
   * Kiểm tra phiên bản cấu trúc Sổ của file ([fileVersion]) so với bản app đang chạy ([appVersion]).
   * File từ bản LockIn mới hơn thì bản này không hiểu hết, nên từ chối.
   * Hiện chỉ có phiên bản 1. Khi có phiên bản 2, file cũ hơn sẽ được chuyển đổi ở đây.
   */
  fun checkSchema(fileVersion: Int, appVersion: Int) {
    require(fileVersion >= 1) { "File sao lưu có phiên bản không hợp lệ ($fileVersion)" }
    require(fileVersion <= appVersion) {
      "File sao lưu từ bản LockIn mới hơn (phiên bản $fileVersion, bản đang cài hiểu tới $appVersion). Hãy cập nhật LockIn trước"
    }
    require(fileVersion == appVersion) { "Chưa hỗ trợ nhập file sao lưu phiên bản $fileVersion" }
  }

  /**
   * Kiểm tra Sổ ngày trong file sao lưu. Trả về danh sách đã xếp theo ngày tăng dần.
   * Luật: ngày đúng dạng, không trùng; mục tiêu và số giây hợp lý; chỉ DÒNG MỚI NHẤT được phép
   * chưa chốt (giống hệt Sổ thật: mọi ngày đã qua đều đã chốt, xem DESIGN 5.4).
   */
  fun checkDays(days: List<DayRow>): List<DayRow> {
    val sorted = days.sortedBy { it.date }
    sorted.forEachIndexed { i, d ->
      require(LocalDates.isValid(d.date)) { "Ngày '${d.date}' không đúng dạng YYYY-MM-DD" }
      require(i == 0 || sorted[i - 1].date != d.date) { "Ngày ${d.date} bị trùng" }
      require(d.baseMin in 1..1440) { "Ngày ${d.date}: mục tiêu gốc phải từ 1 đến 1440 phút" }
      require(d.targetMin >= d.baseMin) { "Ngày ${d.date}: mục tiêu ngày không được nhỏ hơn mục tiêu gốc" }
      require(d.studiedSec in 0..MAX_DAY_SEC) { "Ngày ${d.date}: số giây đã học không hợp lệ" }
      require(d.emergencyUsed >= 0) { "Ngày ${d.date}: số lần mở khẩn cấp không hợp lệ" }
      require(d.closed || i == sorted.lastIndex) { "Ngày ${d.date} chưa chốt sổ nhưng không phải ngày mới nhất" }
    }
    return sorted
  }
}
