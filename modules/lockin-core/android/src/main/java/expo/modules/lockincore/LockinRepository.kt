package expo.modules.lockincore

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.util.TimeZone

/**
 * LockinRepository: "thủ thư" của Sổ, phần đi dây nối Sổ (LockinDatabase), Nhật ký Android
 * (UsageReader) và luật chốt sổ (DayLedger).
 *
 * Mọi thao tác đều chạy trong `synchronized(LOCK)`: dù giao diện, gác cổng (Phase 3) và báo thức
 * (Phase 4) cùng gọi một lúc thì cũng lần lượt từng người, nên không bao giờ chốt sổ hai lần chồng
 * lên nhau (DESIGN 5.4). Mọi thao tác cũng CHỐT SỔ TRƯỚC rồi mới làm việc của mình.
 */
internal class LockinRepository private constructor(context: Context) {

  private val db = LockinDatabase.get(context)
  private val usage = UsageReader(context)

  /** Dòng hôm nay + số lần mở khẩn cấp còn lại (tính ra, không lưu). */
  data class TodayView(val row: DayRow, val emergencyLeft: Int)

  // ===================== Dữ liệu ngày =====================

  fun getToday(nowMs: Long = System.currentTimeMillis()): TodayView = synchronized(LOCK) {
    val settings = readSettings()
    val row = prepareLocked(nowMs, settings)
    TodayView(row, (settings.emergencyPerDay - row.emergencyUsed).coerceAtLeast(0))
  }

  fun getHistory(from: String, to: String, nowMs: Long = System.currentTimeMillis()): List<DayRow> =
    synchronized(LOCK) {
      require(LocalDates.isValid(from) && LocalDates.isValid(to)) { "Ngày phải có dạng YYYY-MM-DD" }
      prepareLocked(nowMs, readSettings())
      db.days(from, to)
    }

  /**
   * Chuẩn bị Sổ trước mọi thao tác:
   *  1. Chốt sổ các ngày đã qua (DayLedger.rollover).
   *  2. Tính lại số giây đã học HÔM NAY rồi lưu vào dòng hôm nay, làm bộ nhớ đệm (DESIGN 5.4).
   * Trả về dòng mới nhất (bình thường chính là dòng hôm nay).
   */
  private fun prepareLocked(nowMs: Long, settings: AppSettings): DayRow {
    val tz = TimeZone.getDefault()
    val today = LocalDates.dateOf(nowMs, tz)
    val measure = studiedMeasurer()

    // 1. Chốt sổ.
    val changes = DayLedger.rollover(db.latestDay(), today, settings.baseTargetMin, settings.debtMode) { date ->
      measure?.invoke(LocalDates.startMs(date, tz), LocalDates.endMs(date, tz))
    }
    if (changes.isNotEmpty()) db.writeDays(changes, nowMs)

    var row = db.latestDay() ?: error("Sổ trống ngay sau khi chốt sổ")

    // 2. Cập nhật số giây hôm nay. Nếu đồng hồ máy bị lùi (dòng mới nhất là ngày "tương lai")
    //    thì giữ nguyên, không ghi số của ngày khác vào dòng này.
    if (!row.closed && row.date == today && measure != null) {
      val sec = measure(LocalDates.startMs(today, tz), nowMs)
      if (sec != null && sec != row.studiedSec) {
        row = row.copy(studiedSec = sec)
        db.updateOpenDay(row)
      }
    }
    return row
  }

  /**
   * Trả về hàm "đo số giây học trong khoảng [start, end)", hoặc null nếu chưa có quyền
   * Truy cập dữ liệu sử dụng. Hàm đo trả về null khi Android không còn dữ liệu của khoảng đó.
   */
  private fun studiedMeasurer(): ((Long, Long) -> Long?)? {
    if (!usage.hasUsageAccess()) return null
    val mandatory = db.mandatoryPackages()
    return { start, end ->
      val m = usage.measure(mandatory, start, end)
      if (m.hasData) m.result.totalMs / 1000 else null
    }
  }

  // ===================== Cài đặt =====================

  fun getSettings(): AppSettings = synchronized(LOCK) { readSettings() }

  /**
   * Lưu một phần cài đặt ([patch] chỉ chứa các mục muốn đổi). Đổi mục tiêu gốc thì áp dụng ngay
   * cho hôm nay, giữ nguyên nợ (DESIGN 5.3). Đổi chế độ trả nợ thì có hiệu lực từ ngày mai,
   * vì chế độ này chỉ được dùng lúc chốt sổ tạo dòng mới (quyết định #19).
   */
  fun saveSettings(patch: Map<String, Any?>, nowMs: Long = System.currentTimeMillis()) = synchronized(LOCK) {
    val updates = encodePatch(patch) // kiểm tra hợp lệ TRƯỚC khi ghi bất cứ thứ gì
    // Chốt sổ trước, để dòng hôm nay tồn tại với mục tiêu CŨ, rồi mới đổi.
    prepareLocked(nowMs, readSettings())

    db.inTransaction {
      db.putSettings(updates)
      val newBase = updates[KEY_BASE]?.toInt()
      val today = db.latestDay()
      if (newBase != null && today != null && !today.closed &&
        today.date == LocalDates.dateOf(nowMs, TimeZone.getDefault()) && today.baseMin != newBase
      ) {
        db.updateOpenDay(DayLedger.withNewBase(today, newBase))
      }
    }
    // Phase 4: hẹn lại báo thức ở đây.
  }

  /** Đọc cài đặt từ Sổ; mục nào chưa lưu hoặc bị hỏng thì dùng giá trị mặc định. */
  private fun readSettings(): AppSettings {
    val raw = db.allSettings()
    val d = AppSettings.DEFAULT
    fun value(key: String): Any? = raw[key]?.let { runCatching { JSONTokener(it).nextValue() }.getOrNull() }
    return AppSettings(
      baseTargetMin = (value(KEY_BASE) as? Number)?.toInt() ?: d.baseTargetMin,
      debtMode = value(KEY_DEBT) as? Boolean ?: d.debtMode,
      reminderTimes = (value(KEY_REMINDERS) as? JSONArray)?.let { a -> List(a.length()) { a.getString(it) } }
        ?: d.reminderTimes,
      emergencyPerDay = (value(KEY_EMERGENCY_PER_DAY) as? Number)?.toInt() ?: d.emergencyPerDay,
      emergencyMinutes = (value(KEY_EMERGENCY_MINUTES) as? Number)?.toInt() ?: d.emergencyMinutes,
      commitmentText = value(KEY_COMMITMENT) as? String ?: d.commitmentText,
      primaryStudyApp = if (KEY_PRIMARY in raw) value(KEY_PRIMARY) as? String else d.primaryStudyApp,
    )
  }

  /**
   * Kiểm tra và đổi [patch] (tên kiểu TypeScript) sang dạng lưu trong Sổ (tên cột → JSON).
   * Sai một mục là báo lỗi ngay, không lưu mục nào.
   */
  private fun encodePatch(patch: Map<String, Any?>): Map<String, String> {
    val out = HashMap<String, String>()
    for ((name, v) in patch) {
      when (name) {
        "baseTargetMin" -> out[KEY_BASE] = intIn(name, v, 1, 1440).toString()
        "debtMode" -> out[KEY_DEBT] = (v as? Boolean ?: bad(name, "phải là true/false")).toString()
        "reminderTimes" -> {
          val list = (v as? List<*>) ?: bad(name, "phải là danh sách giờ")
          val times = list.map { t ->
            (t as? String)?.takeIf { TIME_REGEX.matches(it) } ?: bad(name, "giờ '$t' phải có dạng HH:MM")
          }.distinct().sorted()
          out[KEY_REMINDERS] = JSONArray(times).toString()
        }
        "emergencyPerDay" -> out[KEY_EMERGENCY_PER_DAY] = intIn(name, v, 0, 10).toString()
        "emergencyMinutes" -> out[KEY_EMERGENCY_MINUTES] = intIn(name, v, 1, 60).toString()
        "commitmentText" -> {
          val text = (v as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: bad(name, "không được để trống")
          out[KEY_COMMITMENT] = JSONObject.quote(text)
        }
        "primaryStudyApp" -> out[KEY_PRIMARY] = when (v) {
          null -> "null"
          is String -> JSONObject.quote(v)
          else -> bad(name, "phải là package name hoặc null")
        }
        else -> bad(name, "không có mục cài đặt này")
      }
    }
    return out
  }

  // ===================== Quy tắc app =====================

  fun getRules(): List<AppRule> = synchronized(LOCK) { db.rules() }

  /** Thay toàn bộ danh sách quy tắc. App không có trong danh sách sẽ trở về "Bình thường". */
  fun saveRules(rules: List<AppRule>, nowMs: Long = System.currentTimeMillis()) = synchronized(LOCK) {
    for (r in rules) {
      require(r.packageName.isNotBlank()) { "Thiếu package name" }
      require(r.type == AppRule.MANDATORY || r.type == AppRule.RESTRICTED) { "Loại app không hợp lệ: ${r.type}" }
      require(r.dailyLimitMin == null || r.dailyLimitMin in 1..1440) { "Hạn mức phải từ 1 đến 1440 phút" }
    }
    require(rules.map { it.packageName }.toSet().size == rules.size) { "Một app chỉ được có một quy tắc" }
    // Chốt sổ hôm qua bằng danh sách app học CŨ trước khi đổi danh sách.
    prepareLocked(nowMs, readSettings())
    db.replaceRules(rules, nowMs)
  }

  // ===================== Hàm phụ =====================

  private fun intIn(name: String, v: Any?, min: Int, max: Int): Int {
    val d = (v as? Number)?.toDouble() ?: bad(name, "phải là số")
    if (d % 1.0 != 0.0 || d < min || d > max) bad(name, "phải là số nguyên từ $min đến $max")
    return d.toInt()
  }

  private fun bad(name: String, why: String): Nothing = throw IllegalArgumentException("Cài đặt '$name' $why")

  companion object {
    /** Khóa chung cho mọi thao tác với Sổ (DESIGN 5.4: chốt sổ phải synchronized). */
    private val LOCK = Any()

    private const val KEY_BASE = "base_target_min"
    private const val KEY_DEBT = "debt_mode"
    private const val KEY_REMINDERS = "reminder_times"
    private const val KEY_EMERGENCY_PER_DAY = "emergency_per_day"
    private const val KEY_EMERGENCY_MINUTES = "emergency_minutes"
    private const val KEY_COMMITMENT = "commitment_text"
    private const val KEY_PRIMARY = "primary_study_app"

    private val TIME_REGEX = Regex("""([01]\d|2[0-3]):[0-5]\d""")

    @Volatile private var instance: LockinRepository? = null

    fun get(context: Context): LockinRepository =
      instance ?: synchronized(this) {
        instance ?: LockinRepository(context.applicationContext).also { instance = it }
      }
  }
}
