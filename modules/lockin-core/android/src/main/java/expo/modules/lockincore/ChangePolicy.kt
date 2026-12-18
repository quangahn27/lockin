package expo.modules.lockincore

/**
 * ChangePolicy: lớp THUẦN quyết định một thay đổi quy tắc/cài đặt có được phép không (DESIGN 5.12, bản 6).
 *
 * Vì sao có lớp này: sáng 18/12/2026 (mốc B), TikTok bị khóa, chủ dự án vào LockIn đổi TikTok về "Thường"
 * để xem. Một chạm là xong, không có ma sát gì, nên mở khẩn cấp (phải gõ câu cam kết) trở nên vô dụng.
 *
 * Luật (quyết định #31):
 *  - CHƯA ĐỦ mục tiêu hôm nay thì không được NỚI LUẬT (bỏ giới hạn, hạ mục tiêu... xem looseningsOf).
 *  - SIẾT LUẬT (ngược lại) và thay đổi trung tính (giờ nhắc, app học chính) thì lúc nào cũng được.
 *  - Lối thoát khi đặt nhầm: lần siết luật vừa làm được HOÀN TÁC trong 10 phút, kể cả khi chưa đủ mục tiêu.
 *
 * Lớp này không đọc Sổ: LockinRepository đưa vào trạng thái hiện tại, trạng thái muốn đổi sang và số liệu
 * hôm nay, rồi làm theo kết quả. Nhờ vậy chạy được unit test trên máy Mac.
 */
object ChangePolicy {

  /** Thời gian được hoàn tác lần siết luật gần nhất. */
  const val UNDO_MS = 10 * 60_000L

  /** Toàn bộ "luật" đang áp dụng: cài đặt và quy tắc app. */
  data class State(val settings: AppSettings, val rules: List<AppRule>)

  /** Trạng thái ngay TRƯỚC chuỗi lần siết luật gần nhất, và lúc của lần siết cuối cùng trong chuỗi. */
  data class Snapshot(val state: State, val atMs: Long)

  sealed class Decision {
    /** Được phép. [snapshot]: trạng thái cần nhớ để hoàn tác sau này (null = không nhớ gì). */
    data class Allowed(val snapshot: Snapshot?) : Decision()

    /** Bị từ chối, [message] là câu báo cho người dùng. */
    data class Refused(val message: String) : Decision()
  }

  /**
   * Quyết định đổi từ [current] sang [proposed].
   * @param met hôm nay đã đủ mục tiêu chưa; [missingMin] số phút còn thiếu (để ghi vào câu báo).
   * @param snapshot trạng thái đã nhớ từ lần siết luật trước (có thể đã quá 10 phút).
   */
  fun decide(
    current: State,
    proposed: State,
    met: Boolean,
    missingMin: Int,
    snapshot: Snapshot?,
    nowMs: Long,
  ): Decision {
    val loose = looseningsOf(current, proposed)
    // Trạng thái đã nhớ chỉ còn giá trị trong 10 phút sau lần siết cuối.
    val valid = snapshot?.takeIf { nowMs - it.atMs in 0..UNDO_MS }
    // "Hoàn tác": trạng thái mới KHÔNG lỏng hơn trạng thái trước lần siết, tức chỉ là quay lại (một phần) như cũ.
    val isUndo = valid != null && looseningsOf(valid.state, proposed).isEmpty()

    if (loose.isNotEmpty() && !met && !isUndo) {
      return Decision.Refused(
        "Chưa đủ mục tiêu hôm nay (còn thiếu $missingMin phút): chưa thể ${loose.first()}. " +
          "Học đủ rồi mới nới luật được.",
      )
    }

    // Nhớ gì cho lần sau?
    //  - Chuỗi siết luật tiếp tục (giữ trạng thái trước lần siết ĐẦU TIÊN) nếu thay đổi này không nới luật,
    //    hoặc chỉ là hoàn tác. Một lần nới luật thật (lúc đã đủ mục tiêu) thì chuỗi bị cắt.
    val keepChain = valid != null && (isUndo || loose.isEmpty())
    val base = if (keepChain) valid!!.state else current
    val next = when {
      // Có siết luật: nhớ trạng thái gốc, 10 phút tính lại từ lần siết này.
      tightens(current, proposed) -> Snapshot(base, nowMs)
      // Không siết gì: giữ nguyên trạng thái đã nhớ (không kéo dài 10 phút), hoặc bỏ nếu chuỗi bị cắt.
      keepChain -> valid
      else -> null
    }
    return Decision.Allowed(next)
  }

  /**
   * Nhập file sao lưu có được không. Nhập sẽ THAY TOÀN BỘ quy tắc, nên chưa đủ mục tiêu thì nhập một file cũ
   * có TikTok là "Thường" là lách được. Ngoại lệ: chưa có app Giới hạn nào (vừa cài lại app), không có gì
   * để lách. Trả về câu báo lỗi, hoặc null nếu được nhập.
   */
  fun importRefusal(hasRestricted: Boolean, met: Boolean, missingMin: Int): String? =
    if (met || !hasRestricted) {
      null
    } else {
      "Chưa đủ mục tiêu hôm nay (còn thiếu $missingMin phút): chưa thể nhập file sao lưu, vì nhập sẽ thay " +
        "toàn bộ quy tắc app. Học đủ rồi mới nhập được."
    }

  /** Đổi từ [old] sang [new] có siết luật chỗ nào không (= đổi ngược lại thì là nới luật). */
  fun tightens(old: State, new: State): Boolean = looseningsOf(new, old).isNotEmpty()

  /**
   * Các chỗ NỚI LUẬT khi đổi từ [old] sang [new] (DESIGN 5.12), mỗi chỗ là một cụm từ để ghép vào câu báo
   * "chưa thể ...". Danh sách trống = không nới luật chỗ nào.
   */
  fun looseningsOf(old: State, new: State): List<String> {
    val out = ArrayList<String>()
    val o = old.settings
    val n = new.settings

    if (n.baseTargetMin < o.baseTargetMin) out += "hạ mục tiêu gốc từ ${o.baseTargetMin} xuống ${n.baseTargetMin} phút"
    if (o.debtMode && !n.debtMode) out += "tắt chế độ trả nợ"
    if (n.emergencyPerDay > o.emergencyPerDay) out += "tăng số lượt mở khẩn cấp"
    if (n.emergencyMinutes > o.emergencyMinutes) out += "tăng thời gian mở khẩn cấp"
    // Đổi câu cam kết theo hướng nào cũng tính: không thể biết câu mới khó hay dễ gõ hơn (đổi thành "a" là quá dễ).
    if (n.commitmentText != o.commitmentText) out += "đổi câu cam kết"
    // "HH:MM" so sánh chuỗi cũng chính là so sánh giờ ("08:30" < "09:00").
    if (n.lockStartTime > o.lockStartTime) out += "dời giờ bắt đầu khóa từ ${o.lockStartTime} sang ${n.lockStartTime}"

    val oldRules = old.rules.associateBy { it.packageName }
    val newRules = new.rules.associateBy { it.packageName }
    for (pkg in (oldRules.keys + newRules.keys).sorted()) {
      val before = oldRules[pkg]
      val after = newRules[pkg]
      val label = after?.label ?: before?.label ?: pkg
      val wasRestricted = before?.type == AppRule.RESTRICTED
      val isRestricted = after?.type == AppRule.RESTRICTED

      // Thêm app học: thời gian dùng app đó được tính là học (đặt TikTok là Bắt buộc là lách được).
      if (after?.type == AppRule.MANDATORY && before?.type != AppRule.MANDATORY) out += "đặt $label là app Bắt buộc"
      if (wasRestricted && !isRestricted) out += "bỏ giới hạn $label"
      if (wasRestricted && isRestricted) {
        if (before!!.lockUntilKpi && !after!!.lockUntilKpi) out += "tắt khóa đến khi đủ mục tiêu của $label"
        val oldLimit = before.dailyLimitMin
        val newLimit = after!!.dailyLimitMin
        if (oldLimit != null && (newLimit == null || newLimit > oldLimit)) {
          out += if (newLimit == null) "bỏ hạn mức của $label" else "tăng hạn mức của $label"
        }
      }
    }
    return out
  }
}
