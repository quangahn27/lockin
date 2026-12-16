package expo.modules.lockincore

/**
 * Một dòng trong Sổ ngày (bảng day_log, DESIGN mục 6). Mỗi ngày đúng một dòng.
 *
 * Không có cột "nợ" hay "đạt/không đạt": hai thứ đó TÍNH RA được từ các cột còn lại
 * (nguyên tắc 4: không lưu thứ có thể tính lại).
 */
data class DayRow(
  val date: String,       // "YYYY-MM-DD" theo giờ địa phương
  val baseMin: Int,       // mục tiêu gốc của CHÍNH ngày đó
  val targetMin: Int,     // mục tiêu ngày = gốc + nợ
  val studiedSec: Long,   // số giây đã học
  val emergencyUsed: Int, // số lần đã mở khẩn cấp
  val closed: Boolean,    // true = đã chốt sổ, không bao giờ sửa nữa
) {
  /** Nợ chuyển từ hôm trước sang, tính ra từ mục tiêu ngày trừ mục tiêu gốc. */
  val debtMin: Int get() = targetMin - baseMin

  /** Ngày đạt khi số giây đã học ≥ mục tiêu ngày (DESIGN 5.9). */
  val met: Boolean get() = studiedSec >= targetMin * 60L
}

/**
 * DayLedger: lớp THUẦN chứa luật chốt sổ và tính nợ (DESIGN 5.3, 5.4).
 *
 * Lớp này không đọc/ghi Sổ, không hỏi Android. Nó nhận trạng thái hiện tại, rồi trả về
 * "danh sách các dòng cần ghi". Phần đi dây (LockinRepository) sẽ ghi các dòng đó vào SQLite.
 * Tách như vậy để unit test được mọi tình huống (đổi mục tiêu, tắt máy nhiều ngày...) trên máy Mac.
 */
object DayLedger {

  /**
   * Nợ chuyển sang ngày hôm sau, tính từ dòng [prev] (DESIGN 5.3):
   *   nợ = max(0, làm tròn lên((mục tiêu ngày × 60 − số giây đã học) / 60))
   * Ví dụ thiếu 9 phút 30 giây thì nợ 10 phút. Học dư thì nợ 0, không có "nợ âm".
   */
  fun debtFrom(prev: DayRow): Int {
    val missingSec = prev.targetMin * 60L - prev.studiedSec
    if (missingSec <= 0) return 0
    return ((missingSec + 59) / 60).toInt() // chia rồi làm tròn LÊN
  }

  /**
   * Chốt sổ (DESIGN 5.4). Đóng lần lượt từng ngày cũ chưa chốt, mỗi lần đóng thì tạo dòng
   * cho ngày kế tiếp, cho đến khi có dòng của [today].
   *
   * @param latest         dòng mới nhất trong Sổ (null nếu Sổ còn trống)
   * @param today          ngày hiện tại theo giờ địa phương
   * @param baseTargetMin  mục tiêu gốc HIỆN TẠI (dùng cho các dòng mới tạo)
   * @param debtMode       chế độ trả nợ HIỆN TẠI. Vì nó chỉ được dùng lúc tạo dòng mới, nên
   *                       bật/tắt hôm nay sẽ có hiệu lực từ ngày mai (quyết định #19)
   * @param studiedSecOf   hỏi Nhật ký Android "ngày X đã học bao nhiêu giây?". Trả về null nếu
   *                       Android không còn dữ liệu ngày đó; khi ấy dùng số đã lưu trong dòng
   * @return các dòng cần ghi vào Sổ, theo thứ tự ngày, mỗi ngày MỘT dòng ở trạng thái cuối cùng
   *         (ngày bị bỏ lỡ khi tắt máy sẽ có sẵn closed = true). Rỗng = không có gì thay đổi.
   */
  fun rollover(
    latest: DayRow?,
    today: String,
    baseTargetMin: Int,
    debtMode: Boolean,
    studiedSecOf: (String) -> Long?,
  ): List<DayRow> {
    // Sổ trống (lần đầu dùng app): tạo dòng hôm nay, chưa có nợ.
    if (latest == null) {
      return listOf(DayRow(today, baseTargetMin, baseTargetMin, 0, 0, closed = false))
    }

    // Giữ trạng thái CUỐI CÙNG của mỗi ngày (theo thứ tự ngày): một ngày bị bỏ lỡ được
    // "tạo" rồi "chốt" ngay, nhưng chỉ cần ghi vào Sổ một lần.
    val out = LinkedHashMap<String, DayRow>()
    var cur: DayRow = latest
    while (true) {
      if (!cur.closed) {
        // Dòng của hôm nay (hoặc "tương lai" nếu đồng hồ máy bị lùi): chưa đến lúc chốt.
        if (cur.date >= today) break
        // Ngày đã qua: lấy số giây thật từ Android (nếu còn), rồi đóng sổ ngày đó.
        val studied = studiedSecOf(cur.date) ?: cur.studiedSec
        cur = cur.copy(studiedSec = studied, closed = true)
        out[cur.date] = cur
      }
      // Tạo dòng cho ngày kế tiếp, nhưng không tạo quá hôm nay.
      val next = LocalDates.next(cur.date)
      if (next > today) break
      cur = newDay(next, baseTargetMin, debtMode, prev = cur)
      out[cur.date] = cur
    }
    return out.values.toList()
  }

  /** Tạo dòng mới cho ngày [date]: mục tiêu ngày = gốc + nợ của ngày hôm trước (nếu bật trả nợ). */
  fun newDay(date: String, baseTargetMin: Int, debtMode: Boolean, prev: DayRow): DayRow {
    val debt = if (debtMode) debtFrom(prev) else 0
    return DayRow(date, baseTargetMin, baseTargetMin + debt, 0, 0, closed = false)
  }

  /**
   * Đổi mục tiêu gốc giữa ngày (DESIGN 5.3): áp dụng ngay cho hôm nay, phần nợ giữ nguyên.
   * Ví dụ hôm nay gốc 20 + nợ 10 = 30; đổi gốc thành 30 thì mục tiêu ngày thành 30 + 10 = 40.
   */
  fun withNewBase(today: DayRow, newBaseMin: Int): DayRow {
    require(!today.closed) { "Không được sửa dòng đã chốt sổ (${today.date})" }
    return today.copy(baseMin = newBaseMin, targetMin = newBaseMin + today.debtMin)
  }
}
