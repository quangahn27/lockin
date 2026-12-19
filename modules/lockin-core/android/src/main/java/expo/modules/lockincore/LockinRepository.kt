package expo.modules.lockincore

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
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
  private val system = SystemPackages.get(context)

  /**
   * Dòng hôm nay + số lần mở khẩn cấp còn lại (tính ra, không lưu) + lần siết luật vừa làm còn được hoàn tác
   * đến lúc nào (DESIGN 5.12; null = không có gì để hoàn tác).
   */
  data class TodayView(val row: DayRow, val emergencyLeft: Int, val undoUntilMs: Long?)

  /**
   * Kết quả kiểm tra của gác cổng cho một app: quyết định của LockDecider, kèm dữ liệu đã dùng để
   * quyết định (để ghi nhật ký và hiện lên màn khóa).
   */
  data class GateCheck(
    val packageName: String,
    val rule: AppRule?,
    val input: LockDecider.Input,
    val decision: LockDecider.Decision,
    /** Dòng Sổ đã dùng để lấy mục tiêu ngày (có cả phần nợ). */
    val row: DayRow,
    /** App học chính, mở bằng nút "Mở app học ngay" trên màn khóa (null nếu chưa có app học). */
    val studyPackage: String?,
    /** Số lượt mở khẩn cấp còn lại hôm nay: 0 thì màn khóa ẩn nút "Mở khẩn cấp" (DESIGN 5.6). */
    val emergencyLeft: Int,
    /** Mỗi lượt mở khẩn cấp được bao nhiêu phút (ghi trên nút của màn khóa). */
    val emergencyMinutes: Int,
  )

  /**
   * Bộ nhớ đệm sự kiện của Nhật ký Android hôm nay (DESIGN 5.5: "giữ tạm khoảng 10 giây").
   * Mỗi lần chuyển app, gác cổng cần biết số phút học và số phút đã dùng app; đọc nhật ký cả ngày
   * mỗi lần như vậy thì tốn pin, nên đọc một lần rồi dùng lại trong 10 giây.
   */
  private data class EventsCache(val dayStartMs: Long, val fetchedAtMs: Long, val events: UsageReader.Events)
  private var eventsCache: EventsCache? = null

  /**
   * Trạng thái luật ngay trước lần siết luật gần nhất, để được HOÀN TÁC trong 10 phút (DESIGN 5.12).
   * Chỉ giữ trong bộ nhớ: tiến trình LockIn bị Android dọn thì mất quyền hoàn tác (hiếm, chấp nhận).
   */
  private var undoSnapshot: ChangePolicy.Snapshot? = null

  // ===================== Dữ liệu ngày =====================

  fun getToday(nowMs: Long = System.currentTimeMillis()): TodayView = synchronized(LOCK) {
    val settings = readSettings()
    val row = prepareLocked(nowMs, settings)
    val undoUntil = undoSnapshot?.let { it.atMs + ChangePolicy.UNDO_MS }?.takeIf { it > nowMs }
    TodayView(row, EmergencyPolicy.left(settings.emergencyPerDay, row, todayOf(nowMs)), undoUntil)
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
   * [maxAgeMs]: được dùng lại sự kiện đã đọc cách đây tối đa bao lâu (0 = luôn đọc mới).
   */
  private fun prepareLocked(nowMs: Long, settings: AppSettings, maxAgeMs: Long = 0): DayRow =
    refreshTodayLocked(rolloverLocked(nowMs, settings), nowMs, maxAgeMs)

  /** Bước 1: chốt sổ các ngày đã qua. Trả về dòng mới nhất. */
  private fun rolloverLocked(nowMs: Long, settings: AppSettings): DayRow {
    val tz = TimeZone.getDefault()
    val today = LocalDates.dateOf(nowMs, tz)
    // "by lazy": chỉ chuẩn bị hàm đo khi thật sự có ngày cần chốt (hầu hết các lần là không có).
    val measure by lazy { studiedMeasurer() }

    val changes = DayLedger.rollover(db.latestDay(), today, settings.baseTargetMin, settings.debtMode) { date ->
      measure?.invoke(LocalDates.startMs(date, tz), LocalDates.endMs(date, tz))
    }
    if (changes.isNotEmpty()) {
      db.writeDays(changes, nowMs)
      eventsCache = null // đã sang ngày mới, sự kiện đã nhớ là của ngày cũ
    }
    return db.latestDay() ?: error("Sổ trống ngay sau khi chốt sổ")
  }

  /**
   * Bước 2: cập nhật số giây đã học của dòng hôm nay. Nếu đồng hồ máy bị lùi (dòng mới nhất là
   * ngày "tương lai") thì giữ nguyên, không ghi số của ngày khác vào dòng này (DESIGN 5.4).
   */
  private fun refreshTodayLocked(row: DayRow, nowMs: Long, maxAgeMs: Long): DayRow {
    val tz = TimeZone.getDefault()
    val today = LocalDates.dateOf(nowMs, tz)
    if (row.closed || row.date != today) return row
    val events = todayEventsLocked(nowMs, maxAgeMs) ?: return row
    if (!events.hasData) return row // Android không có sự kiện nào hôm nay: giữ số đã lưu
    val sec = UsageCalculator.compute(events.list, db.mandatoryPackages(), LocalDates.startMs(today, tz), nowMs)
      .totalMs / 1000
    if (sec == row.studiedSec) return row
    val updated = row.copy(studiedSec = sec)
    db.updateOpenDay(updated)
    return updated
  }

  /**
   * Sự kiện của Nhật ký Android từ 00:00 hôm nay đến giờ. Dùng lại bản đã đọc nếu chưa quá [maxAgeMs].
   * Trả về null nếu chưa có quyền Truy cập dữ liệu sử dụng hoặc Android không cho đọc.
   */
  private fun todayEventsLocked(nowMs: Long, maxAgeMs: Long): UsageReader.Events? {
    if (!usage.hasUsageAccess()) return null
    val dayStart = LocalDates.startOfDayMs(nowMs, TimeZone.getDefault())
    eventsCache?.let { c ->
      if (c.dayStartMs == dayStart && nowMs - c.fetchedAtMs in 0..maxAgeMs) return c.events
    }
    val events = usage.readEvents(dayStart, nowMs) ?: return null
    eventsCache = EventsCache(dayStart, nowMs, events)
    return events
  }

  // ===================== Gác cổng =====================

  /**
   * Gác cổng hỏi: app [packageName] vừa lên màn hình, khóa hay cho qua? (DESIGN 5.5 bước 2 → 7)
   * [maxAgeMs]: lần chuyển app bình thường thì dùng số liệu đệm 10 giây; lần "hẹn kiểm tra lại"
   * (hạn mức sắp hết, hết giờ mở khẩn cấp) thì truyền 0 để đọc số mới nhất.
   */
  fun checkGate(packageName: String, nowMs: Long, maxAgeMs: Long): GateCheck = synchronized(LOCK) {
    val settings = readSettings()
    val (row, input) = gateInputLocked(packageName, nowMs, maxAgeMs, settings)
    val decision = LockDecider.decide(input)
    val blocked = decision is LockDecider.Decision.Block
    GateCheck(
      packageName, input.rule, input, decision, row,
      studyPackage = if (blocked) studyPackageLocked(settings) else null,
      emergencyLeft = EmergencyPolicy.left(settings.emergencyPerDay, row, todayOf(nowMs)),
      emergencyMinutes = settings.emergencyMinutes,
    )
  }

  /**
   * Gom dữ liệu để LockDecider quyết định cho app [packageName]: chốt sổ nếu cần (bước 2), rồi với
   * app bị giới hạn thì đọc số giây đã học, thời gian đã dùng app và phiên mở khẩn cấp.
   * Trả về dòng Sổ đã dùng và dữ liệu đầu vào cho LockDecider.
   */
  private fun gateInputLocked(
    packageName: String,
    nowMs: Long,
    maxAgeMs: Long,
    settings: AppSettings,
  ): Pair<DayRow, LockDecider.Input> {
    val tz = TimeZone.getDefault()
    var row = rolloverLocked(nowMs, settings) // bước 2: chốt sổ nếu cần
    val rule = db.rule(packageName)
    val restricted = rule?.type == AppRule.RESTRICTED
    // Giờ bắt đầu khóa hôm nay và ngày mai (DESIGN 5.11).
    val (lockStart, nextLockStart) = LockDecider.lockStarts(nowMs, settings.lockStartTime, tz)

    // App không bị giới hạn (đa số các lần chuyển app): trả lời ngay, không đọc nhật ký Android.
    var usedMs: Long? = null
    var emergencyUntil: Long? = null
    if (restricted) {
      row = refreshTodayLocked(row, nowMs, maxAgeMs)
      emergencyUntil = db.emergencyUntil(packageName)
      // Hạn mức chỉ tính thời gian dùng TỪ giờ bắt đầu khóa (trước đó là giờ tự do). Chưa tới giờ đó thì
      // không cần đọc: LockDecider cho qua ngay ở bước 3b.
      if (rule?.dailyLimitMin != null && nowMs >= lockStart) {
        usedMs = todayEventsLocked(nowMs, maxAgeMs)?.let { ev ->
          UsageCalculator.compute(ev.list, setOf(packageName), lockStart, nowMs).totalMs
        }
      }
    }

    return row to LockDecider.Input(
      rule = rule,
      nowMs = nowMs,
      emergencyUntilMs = emergencyUntil,
      studiedSec = row.studiedSec,
      targetMin = row.targetMin,
      usedMs = usedMs,
      endOfDayMs = LocalDates.endMs(LocalDates.dateOf(nowMs, tz), tz),
      lockStartMs = lockStart,
      nextLockStartMs = nextLockStart,
    )
  }

  /**
   * Gác cổng bản 8 hỏi: lúc này có cần theo dõi app đang mở không (DESIGN 5.5, luật ở LockDecider.watchPlan).
   * Không có app Giới hạn thì trả lời ngay, không đọc Nhật ký Android.
   */
  fun watchPlan(nowMs: Long, maxAgeMs: Long): LockDecider.Watch = synchronized(LOCK) {
    val rules = db.rules()
    if (rules.none { it.type == AppRule.RESTRICTED }) return@synchronized LockDecider.Watch.Never
    val settings = readSettings()
    val row = prepareLocked(nowMs, settings, maxAgeMs)
    val (lockStart, nextLockStart) = LockDecider.lockStarts(nowMs, settings.lockStartTime, TimeZone.getDefault())
    LockDecider.watchPlan(rules, metTodayLocked(row, nowMs), nowMs, lockStart, nextLockStart)
  }

  // ===================== Mở khẩn cấp (DESIGN 5.7) =====================

  /**
   * Người dùng vừa vượt qua thử thách ở màn "Mở khẩn cấp": cấp phiên cho app [packageName].
   * Luật nằm ở EmergencyPolicy (lớp thuần). Ở đây chỉ lấy số liệu MỚI NHẤT (không dùng số đệm),
   * rồi ghi Sổ: hạn của phiên, số lần đã dùng hôm nay, và một dòng EMERGENCY trong nhật ký gác cổng.
   * Việc mở app do LockinCoreModule làm sau khi hàm này trả về.
   */
  fun grantEmergency(packageName: String, nowMs: Long = System.currentTimeMillis()): EmergencyPolicy.Result =
    synchronized(LOCK) {
      val settings = readSettings()
      val (row, input) = gateInputLocked(packageName, nowMs, maxAgeMs = 0, settings)
      // App có bị khóa không nếu KHÔNG tính phiên khẩn cấp đang có? Chỉ app đang bị chặn mới cần mở (#25).
      val blocked = LockDecider.decide(input.copy(emergencyUntilMs = null)) is LockDecider.Decision.Block
      val result = EmergencyPolicy.decide(
        rule = input.rule,
        blockedWithoutEmergency = blocked,
        activeUntilMs = input.emergencyUntilMs,
        nowMs = nowMs,
        row = row,
        today = todayOf(nowMs),
        perDay = settings.emergencyPerDay,
        minutes = settings.emergencyMinutes,
      )
      if (result is EmergencyPolicy.Result.Granted) {
        db.inTransaction {
          db.deleteExpiredEmergency(nowMs)
          db.setEmergencyUntil(packageName, result.untilMs)
          db.updateOpenDay(row.copy(emergencyUsed = result.usedAfter))
        }
        val label = input.rule?.label ?: packageName
        db.log(
          "EMERGENCY", packageName,
          "$label: mở khẩn cấp đến ${hhmm(result.untilMs)} (lượt ${result.usedAfter}/${settings.emergencyPerDay})",
          nowMs,
        )
      }
      result
    }

  /** App học chính, để màn khóa và thông báo nhắc học mở (null nếu chưa có app học nào). */
  fun studyPackage(): String? = synchronized(LOCK) { studyPackageLocked(readSettings()) }

  /**
   * App học chính (DESIGN 5.6): app đã chọn trong Cài đặt, nếu chưa chọn thì app bắt buộc đầu tiên.
   * App đã chọn mà sau đó bị đổi về "Bình thường" (không còn là app học) thì cũng dùng app bắt buộc đầu tiên.
   */
  private fun studyPackageLocked(settings: AppSettings): String? {
    val mandatory = db.rules().filter { it.type == AppRule.MANDATORY }.map { it.packageName }
    return settings.primaryStudyApp?.takeIf { it in mandatory } ?: mandatory.firstOrNull()
  }

  /** Ghi một dòng vào nhật ký gác cổng (DESIGN 5.10). */
  fun log(type: String, packageName: String?, detail: String?, atMs: Long = System.currentTimeMillis()) =
    synchronized(LOCK) { db.log(type, packageName, detail, atMs) }

  /** Nhật ký gác cổng, dòng mới nhất trước (màn Nhật ký gác cổng, DESIGN 5.10). */
  fun getLog(limit: Int): List<LogRow> = synchronized(LOCK) { db.logs(limit.coerceIn(1, 500)) }

  /** Thời điểm của dòng nhật ký mới nhất (null nếu trống). */
  fun lastLogAt(): Long? = synchronized(LOCK) { db.latestLogAt() }

  fun clearLog() = synchronized(LOCK) { db.clearLog() }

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
    val current = readSettings()
    val row = prepareLocked(nowMs, current)
    // Bản 6 (DESIGN 5.12): chưa đủ mục tiêu thì không được nới luật. Bị từ chối thì báo lỗi, KHÔNG ghi gì.
    val rules = db.rules()
    val snapshot = guardLocked(
      ChangePolicy.State(current, rules),
      ChangePolicy.State(parseSettings(db.allSettings() + updates), rules),
      row, nowMs,
    )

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
    undoSnapshot = snapshot // chỉ nhớ sau khi đã ghi xong
    // Hẹn lại báo thức nhắc học: việc này do LockinCoreModule làm ngay sau khi lưu (DESIGN 7).
  }

  /**
   * Hỏi ChangePolicy (DESIGN 5.12): đổi từ [current] sang [proposed] có được không. Bị từ chối thì báo lỗi
   * (câu tiếng Việt hiện lên giao diện). Được thì trả về trạng thái cần nhớ để hoàn tác, người gọi gán vào
   * [undoSnapshot] SAU KHI đã ghi Sổ thành công.
   */
  private fun guardLocked(
    current: ChangePolicy.State,
    proposed: ChangePolicy.State,
    row: DayRow,
    nowMs: Long,
  ): ChangePolicy.Snapshot? {
    val decision = ChangePolicy.decide(
      current, proposed,
      met = metTodayLocked(row, nowMs),
      missingMin = LockDecider.missingMin(row.studiedSec, row.targetMin),
      snapshot = undoSnapshot,
      nowMs = nowMs,
    )
    return when (decision) {
      is ChangePolicy.Decision.Refused -> throw IllegalStateException(decision.message)
      is ChangePolicy.Decision.Allowed -> decision.snapshot
    }
  }

  /**
   * Hôm nay đã đủ mục tiêu chưa. Dòng mới nhất không phải hôm nay (đồng hồ máy bị lùi, DESIGN 5.4) thì coi như
   * chưa đủ: không có số liệu của hôm nay để biết.
   */
  private fun metTodayLocked(row: DayRow, nowMs: Long): Boolean = row.date == todayOf(nowMs) && row.met

  /** Đọc cài đặt từ Sổ; mục nào chưa lưu hoặc bị hỏng thì dùng giá trị mặc định. */
  private fun readSettings(): AppSettings = parseSettings(db.allSettings())

  /** Đổi các dòng của bảng setting ([raw]: tên cột → JSON) thành AppSettings, mục thiếu thì dùng mặc định. */
  private fun parseSettings(raw: Map<String, String>): AppSettings {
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
      lockStartTime = (value(KEY_LOCK_START) as? String)?.takeIf { TIME_REGEX.matches(it) } ?: d.lockStartTime,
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
        // Quyết định #25: chỉnh được từ 0 đến 2 lượt mỗi ngày.
        "emergencyPerDay" -> out[KEY_EMERGENCY_PER_DAY] = intIn(name, v, 0, 2).toString()
        "emergencyMinutes" -> out[KEY_EMERGENCY_MINUTES] = intIn(name, v, 1, 60).toString()
        "commitmentText" -> {
          val text = (v as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: bad(name, "không được để trống")
          out[KEY_COMMITMENT] = JSONObject.quote(text)
        }
        "lockStartTime" -> {
          val t = (v as? String)?.takeIf { TIME_REGEX.matches(it) } ?: bad(name, "phải có dạng HH:MM")
          out[KEY_LOCK_START] = JSONObject.quote(t)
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

  /** Có app nào bị Giới hạn không (gác cổng bản 8 chỉ chạy khi có, DESIGN 5.5). */
  fun hasRestricted(): Boolean = synchronized(LOCK) { db.rules().any { it.type == AppRule.RESTRICTED } }

  /** Thay toàn bộ danh sách quy tắc. App không có trong danh sách sẽ trở về "Bình thường". */
  fun saveRules(rules: List<AppRule>, nowMs: Long = System.currentTimeMillis()) = synchronized(LOCK) {
    checkRules(rules)
    // Chốt sổ hôm qua bằng danh sách app học CŨ trước khi đổi danh sách.
    val settings = readSettings()
    val row = prepareLocked(nowMs, settings)
    // Bản 6 (DESIGN 5.12): chưa đủ mục tiêu thì không được nới luật (ví dụ đổi TikTok về "Thường").
    val snapshot = guardLocked(ChangePolicy.State(settings, db.rules()), ChangePolicy.State(settings, rules), row, nowMs)
    db.replaceRules(rules, nowMs)
    undoSnapshot = snapshot
  }

  /** Kiểm tra danh sách quy tắc (dùng chung cho "Lưu quy tắc" và "Nhập bản sao lưu"). Sai là báo lỗi. */
  private fun checkRules(rules: List<AppRule>) {
    val protectedPackages = system.get().protectedPackages
    for (r in rules) {
      require(r.packageName.isNotBlank()) { "Thiếu package name" }
      require(r.type == AppRule.MANDATORY || r.type == AppRule.RESTRICTED) { "Loại app không hợp lệ: ${r.type}" }
      require(r.dailyLimitMin == null || r.dailyLimitMin in 1..1440) { "Hạn mức phải từ 1 đến 1440 phút" }
      // DESIGN 5.1: khóa nhầm LockIn, Cài đặt, màn hình chính hay System UI thì người dùng bị kẹt.
      require(r.type != AppRule.RESTRICTED || r.packageName !in protectedPackages) {
        "Không thể giới hạn ${r.label}: đây là LockIn, Cài đặt, màn hình chính hoặc System UI"
      }
    }
    require(rules.map { it.packageName }.toSet().size == rules.size) { "Một app chỉ được có một quy tắc" }
  }

  // ===================== Sao lưu (DESIGN 7: exportData / importData) =====================

  /**
   * Xuất toàn bộ dữ liệu học ra chữ JSON: cài đặt, quy tắc app, Sổ ngày. Chốt sổ trước để số liệu
   * hôm nay là mới nhất. KHÔNG có nhật ký gác cổng (DESIGN 5.10) và phiên mở khẩn cấp (chỉ vài phút).
   */
  fun exportJson(nowMs: Long = System.currentTimeMillis()): String = synchronized(LOCK) {
    val settings = readSettings()
    prepareLocked(nowMs, settings)
    val s = settings
    val json = JSONObject()
      .put("format", BackupPolicy.FORMAT)
      .put("schemaVersion", LockinDatabase.VERSION)
      .put("exportedAt", nowMs)
      .put(
        "settings",
        JSONObject()
          .put("baseTargetMin", s.baseTargetMin)
          .put("debtMode", s.debtMode)
          .put("reminderTimes", JSONArray(s.reminderTimes))
          .put("emergencyPerDay", s.emergencyPerDay)
          .put("emergencyMinutes", s.emergencyMinutes)
          .put("commitmentText", s.commitmentText)
          .put("primaryStudyApp", s.primaryStudyApp ?: JSONObject.NULL)
          .put("lockStartTime", s.lockStartTime),
      )
      .put(
        "appRules",
        JSONArray(
          db.rules().map { r ->
            JSONObject()
              .put("packageName", r.packageName)
              .put("label", r.label)
              .put("type", r.type)
              .put("lockUntilKpi", r.lockUntilKpi)
              .put("dailyLimitMin", r.dailyLimitMin ?: JSONObject.NULL)
          },
        ),
      )
      .put(
        "dayLogs",
        JSONArray(
          db.days("0000-01-01", "9999-12-31").map { d ->
            JSONObject()
              .put("date", d.date)
              .put("baseMin", d.baseMin)
              .put("targetMin", d.targetMin)
              .put("studiedSec", d.studiedSec)
              .put("emergencyUsed", d.emergencyUsed)
              .put("closed", d.closed)
          },
        ),
      )
    json.toString(2)
  }

  /**
   * Nhập bản sao lưu [text]: thay TOÀN BỘ quy tắc, cài đặt và Sổ ngày. Kiểm tra hết TRƯỚC khi ghi
   * (BackupPolicy, checkRules, encodePatch): sai một chỗ là báo lỗi, Sổ giữ nguyên.
   * Sau khi nhập, lần chốt sổ kế tiếp sẽ tự chốt bù các ngày từ lúc xuất file tới hôm nay (DESIGN 5.4).
   */
  fun importJson(text: String, nowMs: Long = System.currentTimeMillis()) = synchronized(LOCK) {
    // Bản 6 (DESIGN 5.12): nhập thay TOÀN BỘ quy tắc, nên chưa đủ mục tiêu thì chỉ nhập được khi chưa có
    // app Giới hạn nào (vừa cài lại app). Kiểm tra trước cả khi đọc file.
    val row = prepareLocked(nowMs, readSettings())
    ChangePolicy.importRefusal(
      hasRestricted = db.rules().any { it.type == AppRule.RESTRICTED },
      met = metTodayLocked(row, nowMs),
      missingMin = LockDecider.missingMin(row.studiedSec, row.targetMin),
    )?.let { throw IllegalStateException(it) }

    val (rules, settings, days) = try {
      parseBackup(text)
    } catch (e: org.json.JSONException) {
      // Thiếu mục hoặc sai kiểu (ví dụ "studiedSec" là chữ): báo lỗi dễ hiểu thay vì lỗi tiếng Anh.
      throw IllegalArgumentException("File sao lưu bị hỏng hoặc thiếu mục (${e.message})")
    }
    db.replaceAll(rules, settings, days, nowMs)
    eventsCache = null
    undoSnapshot = null // luật đã thay toàn bộ, trạng thái đã nhớ không còn đúng
    db.log("IMPORT", null, "Nhập bản sao lưu: ${days.size} ngày, ${rules.size} quy tắc app", nowMs)
  }

  /** Đọc và kiểm tra file sao lưu. Trả về (quy tắc, cài đặt dạng lưu trong Sổ, Sổ ngày). */
  private fun parseBackup(text: String): Triple<List<AppRule>, Map<String, String>, List<DayRow>> {
    val root = JSONObject(text)
    require(root.optString("format") == BackupPolicy.FORMAT) { "Đây không phải file sao lưu của LockIn" }
    BackupPolicy.checkSchema(root.optInt("schemaVersion", 0), LockinDatabase.VERSION)

    // Cài đặt: đọc thành dạng TypeScript rồi đi qua đúng bộ kiểm tra của "Lưu cài đặt".
    val settingsJson = root.optJSONObject("settings") ?: throw IllegalArgumentException("File thiếu phần cài đặt")
    val patch = HashMap<String, Any?>()
    for (key in settingsJson.keys()) patch[key] = plain(settingsJson.get(key))
    val settings = encodePatch(patch)

    val rulesJson = root.optJSONArray("appRules") ?: throw IllegalArgumentException("File thiếu danh sách quy tắc app")
    val rules = List(rulesJson.length()) { i ->
      val o = rulesJson.getJSONObject(i)
      AppRule(
        packageName = o.getString("packageName"),
        label = o.optString("label", o.getString("packageName")),
        type = o.getString("type"),
        lockUntilKpi = o.optBoolean("lockUntilKpi", true),
        dailyLimitMin = if (o.isNull("dailyLimitMin")) null else o.getInt("dailyLimitMin"),
      )
    }
    checkRules(rules)

    val daysJson = root.optJSONArray("dayLogs") ?: throw IllegalArgumentException("File thiếu Sổ ngày")
    val days = BackupPolicy.checkDays(
      List(daysJson.length()) { i ->
        val o = daysJson.getJSONObject(i)
        DayRow(
          date = o.getString("date"),
          baseMin = o.getInt("baseMin"),
          targetMin = o.getInt("targetMin"),
          studiedSec = o.getLong("studiedSec"),
          emergencyUsed = o.optInt("emergencyUsed", 0),
          closed = o.getBoolean("closed"),
        )
      },
    )

    return Triple(rules, settings, days)
  }

  /** Đổi giá trị đọc từ JSON sang dạng Kotlin thường (mảng → List, null của JSON → null). */
  private fun plain(v: Any?): Any? = when (v) {
    JSONObject.NULL -> null
    is JSONArray -> List(v.length()) { plain(v.get(it)) }
    else -> v
  }

  // ===================== Hàm phụ =====================

  private fun todayOf(nowMs: Long): String = LocalDates.dateOf(nowMs, TimeZone.getDefault())

  private fun hhmm(ms: Long): String =
    SimpleDateFormat("HH:mm", Locale.ROOT).apply { timeZone = TimeZone.getDefault() }.format(Date(ms))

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
    private const val KEY_LOCK_START = "lock_start_time"

    private val TIME_REGEX = Regex("""([01]\d|2[0-3]):[0-5]\d""")

    @Volatile private var instance: LockinRepository? = null

    fun get(context: Context): LockinRepository =
      instance ?: synchronized(this) {
        instance ?: LockinRepository(context.applicationContext).also { instance = it }
      }
  }
}
