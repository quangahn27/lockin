package expo.modules.lockincore

/**
 * UsageCalculator: lớp THUẦN, tính "app X đã nằm trên màn hình bao lâu".
 *
 * Lớp này KHÔNG dùng gì của Android. Nó chỉ nhận một danh sách sự kiện (do UsageReader chép
 * ra từ Nhật ký Android) và trả về số mili giây. Nhờ vậy unit test chạy được ngay trên máy Mac,
 * không cần điện thoại, và ta có thể giả lập mọi tình huống khó (học qua 00:00, tắt màn hình...).
 *
 * Cách hiểu đơn giản: mỗi app giống một căn phòng có nhiều cửa (mỗi màn hình, tức Activity, là một cửa).
 *  - RESUMED  = một cửa được mở. Nếu trước đó phòng đóng hết thì BẮT ĐẦU bấm giờ.
 *  - PAUSED   = cửa đó đóng lại. Nếu không còn cửa nào mở thì DỪNG bấm giờ.
 *  - Tắt màn hình / tắt máy = đóng hết mọi cửa của mọi phòng.
 * Một app có thể có 2 màn hình cùng mở (ví dụ một hộp thoại nằm đè lên), nên ta đếm
 * "còn cửa nào mở không" thay vì chỉ nhìn sự kiện cuối cùng. Như vậy không bị tính trùng.
 */
object UsageCalculator {

  /** Các loại sự kiện ta quan tâm, đã đổi từ mã số của Android sang tên dễ đọc. */
  enum class Type {
    RESUMED,    // một màn hình của app hiện lên phía trước
    PAUSED,     // màn hình đó không còn ở phía trước
    STOPPED,    // màn hình bị ẩn hẳn; dùng làm "lưới an toàn" nếu lỡ thiếu sự kiện PAUSED
    SCREEN_OFF, // màn hình điện thoại tắt
    SHUTDOWN,   // máy tắt nguồn (tắt đàng hoàng)
    STARTUP,    // máy vừa bật lên
  }

  data class Event(
    val timeMs: Long,
    val type: Type,
    /** null với sự kiện của cả hệ thống (tắt màn hình, tắt máy...). */
    val packageName: String? = null,
    /** Tên màn hình (Activity) bên trong app. */
    val className: String? = null,
  )

  data class Result(
    /** Số mili giây của TỪNG app. */
    val perAppMs: Map<String, Long>,
    /**
     * Tổng thời gian, tính theo kiểu "hợp các khoảng": nếu 2 app học cùng hiện một lúc
     * (chia đôi màn hình) thì khoảng thời gian đó chỉ được tính MỘT lần.
     */
    val totalMs: Long,
  )

  /**
   * Tính thời gian từng app trong [packages] nằm trên màn hình, chỉ trong khoảng
   * [windowStartMs, windowEndMs] (thường là từ 00:00 hôm nay đến bây giờ).
   *
   * [events] nên được lấy từ TRƯỚC windowStartMs một chút (DESIGN 5.2 lấy dư 2 giờ) để biết
   * app nào đang mở sẵn lúc nửa đêm. Phần nằm ngoài khoảng sẽ bị cắt bỏ ở cuối.
   */
  fun compute(
    events: List<Event>,
    packages: Set<String>,
    windowStartMs: Long,
    windowEndMs: Long,
  ): Result {
    require(windowEndMs >= windowStartMs) { "Khoảng thời gian không hợp lệ" }

    val states = packages.associateWith { AppState() }

    // Thời điểm gần nhất mà "mọi cửa đều bị đóng" (tắt màn hình, tắt máy, bật máy).
    // Dùng cho trường hợp đặc biệt "PAUSED mồ côi" bên dưới.
    var resetAtMs = Long.MIN_VALUE
    // Thời điểm của sự kiện gần nhất bất kỳ: lúc cuối cùng ta biết chắc máy còn chạy.
    var lastEventMs = Long.MIN_VALUE

    // Đóng mọi khoảng đang mở tại thời điểm [atMs].
    fun closeAll(atMs: Long) {
      for (state in states.values) {
        if (state.openClasses.isNotEmpty()) {
          state.intervals += Interval(state.openSinceMs, atMs)
          state.openClasses.clear()
        }
      }
    }

    // sortedBy giữ nguyên thứ tự gốc khi 2 sự kiện trùng thời điểm, đúng thứ tự Android ghi.
    for (e in events.sortedBy { it.timeMs }) {
      when (e.type) {
        Type.SCREEN_OFF, Type.SHUTDOWN -> {
          closeAll(e.timeMs)
          resetAtMs = e.timeMs
        }

        Type.STARTUP -> {
          // Máy vừa bật lên mà vẫn còn khoảng đang mở, tức là lần tắt trước KHÔNG được ghi
          // (sập nguồn, hết pin). Ta không biết máy chết lúc nào, nên chọn cách "thận trọng":
          // chỉ tính đến sự kiện cuối cùng trước đó, vì chỉ lúc đó ta mới biết chắc máy còn sống.
          closeAll(lastEventMs)
          resetAtMs = e.timeMs
        }

        Type.RESUMED -> {
          val state = states[e.packageName]
          if (state != null) {
            // Phòng đang đóng hết mà có cửa mở thì bắt đầu bấm giờ.
            if (state.openClasses.isEmpty()) state.openSinceMs = e.timeMs
            state.openClasses += e.className.orEmpty()
            state.seenAny = true
          }
        }

        Type.PAUSED, Type.STOPPED -> {
          val state = states[e.packageName]
          if (state != null) {
            val removed = state.openClasses.remove(e.className.orEmpty())
            if (removed) {
              // Cửa cuối cùng vừa đóng thì dừng bấm giờ.
              if (state.openClasses.isEmpty()) {
                state.intervals += Interval(state.openSinceMs, e.timeMs)
              }
            } else if (!state.seenAny && e.type == Type.PAUSED) {
              // "PAUSED mồ côi": sự kiện ĐẦU TIÊN ta thấy của app này lại là "đóng".
              // Nghĩa là app đã được mở từ trước khi dữ liệu bắt đầu, nên tính từ lần
              // "đóng hết" gần nhất (nếu không có thì từ đầu khoảng) đến lúc này.
              state.intervals += Interval(resetAtMs, e.timeMs)
            }
            // Các trường hợp còn lại (đóng một cửa vốn không mở) là sự kiện thừa, bỏ qua.
            state.seenAny = true
          }
        }
      }
      lastEventMs = e.timeMs
    }

    // App vẫn đang mở đến tận cuối dữ liệu thì tính đến cuối khoảng (thường là "bây giờ").
    closeAll(windowEndMs)

    // Cắt các khoảng về đúng [windowStartMs, windowEndMs] rồi cộng lại.
    val perAppMs = states.mapValues { (_, state) ->
      totalLength(clipAndMerge(state.intervals, windowStartMs, windowEndMs))
    }
    val allIntervals = states.values.flatMap { it.intervals }
    val totalMs = totalLength(clipAndMerge(allIntervals, windowStartMs, windowEndMs))

    return Result(perAppMs, totalMs)
  }

  // ----- Phần bên dưới là chi tiết nội bộ -----

  /** Một khoảng thời gian [startMs, endMs). */
  private data class Interval(val startMs: Long, val endMs: Long)

  /** Trạng thái đang theo dõi của một app. */
  private class AppState {
    val openClasses = HashSet<String>() // các "cửa" (màn hình) đang mở
    var openSinceMs = 0L                // bắt đầu bấm giờ từ lúc nào
    var seenAny = false                 // đã thấy sự kiện nào của app này chưa
    val intervals = ArrayList<Interval>()
  }

  /** Cắt từng khoảng về [start, end], rồi gộp các khoảng chồng lên nhau để không tính trùng. */
  private fun clipAndMerge(intervals: List<Interval>, start: Long, end: Long): List<Interval> {
    val clipped = intervals
      .map { Interval(maxOf(it.startMs, start), minOf(it.endMs, end)) }
      .filter { it.endMs > it.startMs }
      .sortedBy { it.startMs }

    val merged = ArrayList<Interval>()
    for (cur in clipped) {
      val last = merged.lastOrNull()
      if (last != null && cur.startMs <= last.endMs) {
        merged[merged.size - 1] = Interval(last.startMs, maxOf(last.endMs, cur.endMs))
      } else {
        merged += cur
      }
    }
    return merged
  }

  private fun totalLength(intervals: List<Interval>): Long = intervals.sumOf { it.endMs - it.startMs }

  /**
   * App đang ở trên màn hình theo Nhật ký Android (gác cổng dùng, DESIGN 5.5).
   *
   * Cách tính: app được mở lên (RESUMED) GẦN NHẤT, bỏ qua các [overlays] (lớp phủ như hộp thoại xin
   * quyền, bảng chia sẻ, bàn phím). Lý do bỏ qua lớp phủ: khi YouTube hiện hộp thoại xin quyền, hộp
   * thoại là thứ "được mở lên" sau cùng, nhưng bên dưới vẫn là YouTube và vẫn nhìn thấy YouTube.
   * Tắt màn hình hoặc tắt máy thì coi như không còn app nào trên màn hình.
   * Trả về null nếu không xác định được.
   */
  fun foregroundPackage(events: List<Event>, overlays: Set<String>): String? =
    advanceForeground(null, events, overlays)

  /**
   * Giống [foregroundPackage], nhưng bắt đầu từ app [previous] đã biết trước đó (bản 8, DESIGN 5.5).
   *
   * Gác cổng bản 8 đọc Nhật ký Android mỗi 0,4 giây, mỗi lần chỉ đọc phần MỚI (chồng lên vài giây trước
   * cho chắc). Đoạn mới không có sự kiện nào liên quan thì app trên màn hình vẫn là [previous].
   * Đọc chồng lên đoạn cũ không sao: kết quả chỉ phụ thuộc vào sự kiện liên quan CUỐI CÙNG, nên đọc lại
   * vài sự kiện cũ theo đúng thứ tự vẫn ra cùng một kết quả.
   */
  fun advanceForeground(previous: String?, events: List<Event>, overlays: Set<String>): String? {
    var current: String? = previous
    for (e in events.sortedBy { it.timeMs }) { // sortedBy giữ nguyên thứ tự các sự kiện cùng thời điểm
      when (e.type) {
        Type.RESUMED -> if (e.packageName != null && e.packageName !in overlays) current = e.packageName
        Type.SCREEN_OFF, Type.SHUTDOWN, Type.STARTUP -> current = null
        else -> Unit
      }
    }
    return current
  }
}
