package expo.modules.lockincore

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log

/**
 * LockinDatabase: cuốn "Sổ" (file lockin.db, DESIGN mục 6).
 *
 * Chỉ Kotlin đọc/ghi file này ("một sổ, một thủ thư"). TypeScript muốn đọc/ghi thì phải gọi
 * hàm của module. Lớp này chỉ lo LƯU và ĐỌC; mọi luật (chốt sổ, nợ...) nằm ở DayLedger.
 *
 * Phiên bản cấu trúc (schema) được Android lưu trong `PRAGMA user_version`. Muốn đổi cấu trúc:
 * tăng VERSION và viết code chuyển đổi trong onUpgrade (quy tắc 7), KHÔNG sửa SCHEMA_V1.
 */
/** Một dòng nhật ký gác cổng (DESIGN 5.10). */
internal data class LogRow(val atMs: Long, val type: String, val packageName: String?, val detail: String?)

internal class LockinDatabase private constructor(context: Context) :
  SQLiteOpenHelper(context, DB_NAME, null, VERSION) {

  /** Chạy MỘT lần duy nhất, khi file lockin.db chưa tồn tại. Tạo đủ 5 bảng theo DESIGN mục 6. */
  override fun onCreate(db: SQLiteDatabase) {
    SCHEMA_V1.forEach(db::execSQL)
  }

  /** Chạy khi VERSION tăng lên. Hiện chưa có phiên bản nào sau phiên bản 1. */
  override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
    // Ví dụ sau này: if (oldVersion < 2) db.execSQL("ALTER TABLE ...")
  }

  /**
   * Chạy [block] trong MỘT giao dịch: hoặc ghi được hết, hoặc không ghi gì (nếu có lỗi giữa chừng).
   * Tránh trường hợp sập app giữa lúc chốt sổ làm Sổ bị "nửa vời".
   */
  fun <T> inTransaction(block: () -> T): T {
    val db = writableDatabase
    db.beginTransaction()
    try {
      val result = block()
      db.setTransactionSuccessful()
      return result
    } finally {
      db.endTransaction()
    }
  }

  // ===================== Sổ ngày (day_log) =====================

  /** Dòng có ngày lớn nhất (dòng mới nhất), hoặc null nếu Sổ trống. */
  fun latestDay(): DayRow? =
    readableDatabase.rawQuery("SELECT * FROM day_log ORDER BY date DESC LIMIT 1", null).use { c ->
      if (c.moveToFirst()) c.toDayRow() else null
    }

  fun day(date: String): DayRow? =
    readableDatabase.rawQuery("SELECT * FROM day_log WHERE date = ?", arrayOf(date)).use { c ->
      if (c.moveToFirst()) c.toDayRow() else null
    }

  /** Các dòng từ ngày [from] đến ngày [to] (tính cả 2 đầu), xếp theo ngày tăng dần. */
  fun days(from: String, to: String): List<DayRow> =
    readableDatabase.rawQuery(
      "SELECT * FROM day_log WHERE date >= ? AND date <= ? ORDER BY date",
      arrayOf(from, to),
    ).use { c ->
      val out = ArrayList<DayRow>()
      while (c.moveToNext()) out += c.toDayRow()
      out
    }

  /**
   * Ghi kết quả chốt sổ. Mỗi ngày vừa được chốt thì ghi thêm một dòng ROLLOVER vào nhật ký gác cổng.
   * Lưới an toàn (quy tắc 8): dòng đã chốt trong Sổ thì KHÔNG BAO GIỜ bị ghi đè, kể cả khi
   * có lỗi ở chỗ khác gửi nhầm xuống.
   */
  fun writeDays(rows: List<DayRow>, nowMs: Long) = inTransaction {
    for (row in rows) {
      val existing = day(row.date)
      if (existing?.closed == true) {
        Log.w(TAG, "Bỏ qua ghi đè dòng đã chốt ${row.date}")
        continue
      }
      writableDatabase.insertWithOnConflict("day_log", null, row.toValues(), SQLiteDatabase.CONFLICT_REPLACE)
      if (row.closed) {
        log(
          "ROLLOVER", null,
          "Chốt ${row.date}: học ${row.studiedSec / 60}/${row.targetMin} phút" +
            if (row.debtMin > 0) " (gồm ${row.debtMin} phút nợ)" else "",
          nowMs,
        )
      }
    }
  }

  /** Cập nhật dòng CHƯA chốt (số giây đã học, mục tiêu khi đổi mục tiêu gốc...). Dòng đã chốt thì bỏ qua. */
  fun updateOpenDay(row: DayRow): Boolean {
    val n = writableDatabase.update("day_log", row.toValues(), "date = ? AND closed = 0", arrayOf(row.date))
    return n == 1
  }

  // ===================== Cài đặt (setting) =====================

  /** Toàn bộ cài đặt đã lưu, dạng khóa → chuỗi JSON. Khóa chưa lưu thì không có trong map. */
  fun allSettings(): Map<String, String> =
    readableDatabase.rawQuery("SELECT key, value FROM setting", null).use { c ->
      val out = HashMap<String, String>()
      while (c.moveToNext()) out[c.getString(0)] = c.getString(1)
      out
    }

  fun putSettings(values: Map<String, String>) = inTransaction {
    for ((key, value) in values) {
      val cv = ContentValues().apply {
        put("key", key)
        put("value", value)
      }
      writableDatabase.insertWithOnConflict("setting", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }
  }

  // ===================== Quy tắc app (app_rule) =====================

  fun rules(): List<AppRule> =
    readableDatabase.rawQuery("SELECT * FROM app_rule ORDER BY type, label", null).use { c ->
      val out = ArrayList<AppRule>()
      while (c.moveToNext()) out += c.toAppRule()
      out
    }

  /** Quy tắc của MỘT app, hoặc null nếu app là "Bình thường". Gác cổng gọi hàm này mỗi lần chuyển app. */
  fun rule(packageName: String): AppRule? =
    readableDatabase.rawQuery("SELECT * FROM app_rule WHERE package_name = ?", arrayOf(packageName)).use { c ->
      if (c.moveToFirst()) c.toAppRule() else null
    }

  /** Package name của các app bắt buộc (app học). */
  fun mandatoryPackages(): Set<String> =
    readableDatabase.rawQuery(
      "SELECT package_name FROM app_rule WHERE type = ?", arrayOf(AppRule.MANDATORY),
    ).use { c ->
      val out = HashSet<String>()
      while (c.moveToNext()) out += c.getString(0)
      out
    }

  /**
   * Thay TOÀN BỘ danh sách quy tắc bằng [rules]. App nào không có trong danh sách sẽ trở về
   * "Bình thường". Quy tắc không đổi thì giữ nguyên thời điểm cập nhật (updated_at) cũ.
   */
  fun replaceRules(rules: List<AppRule>, nowMs: Long) = inTransaction {
    val old = rules().associateBy { it.packageName }
    val oldUpdatedAt = readableDatabase.rawQuery("SELECT package_name, updated_at FROM app_rule", null).use { c ->
      val m = HashMap<String, Long>()
      while (c.moveToNext()) m[c.getString(0)] = c.getLong(1)
      m
    }
    writableDatabase.delete("app_rule", null, null)
    for (rule in rules) {
      val unchanged = old[rule.packageName] == rule
      val cv = ContentValues().apply {
        put("package_name", rule.packageName)
        put("label", rule.label)
        put("type", rule.type)
        put("lock_until_kpi", if (rule.lockUntilKpi) 1 else 0)
        if (rule.dailyLimitMin == null) putNull("daily_limit_min") else put("daily_limit_min", rule.dailyLimitMin)
        put("updated_at", if (unchanged) oldUpdatedAt[rule.packageName] ?: nowMs else nowMs)
      }
      writableDatabase.insertOrThrow("app_rule", null, cv)
    }
  }

  // ===================== Mở khẩn cấp (emergency_unlock) =====================

  /** Hạn của phiên mở khẩn cấp cho app này (mili giây), hoặc null nếu không có. Có thể đã hết hạn. */
  fun emergencyUntil(packageName: String): Long? =
    readableDatabase.rawQuery(
      "SELECT until_ms FROM emergency_unlock WHERE package_name = ?", arrayOf(packageName),
    ).use { c -> if (c.moveToFirst()) c.getLong(0) else null }

  /** Ghi phiên mở khẩn cấp mới cho app này (thay phiên cũ nếu có). Mỗi app chỉ có một dòng. */
  fun setEmergencyUntil(packageName: String, untilMs: Long) {
    val cv = ContentValues().apply {
      put("package_name", packageName)
      put("until_ms", untilMs)
    }
    writableDatabase.insertWithOnConflict("emergency_unlock", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
  }

  /** Dọn các phiên đã hết hạn, để bảng không phình ra theo thời gian. */
  fun deleteExpiredEmergency(nowMs: Long) {
    writableDatabase.delete("emergency_unlock", "until_ms <= ?", arrayOf(nowMs.toString()))
  }

  // ===================== Nhập bản sao lưu =====================

  /**
   * Nhập bản sao lưu: XÓA rồi ghi lại toàn bộ quy tắc, cài đặt và Sổ ngày, trong MỘT giao dịch
   * (lỗi giữa chừng thì Sổ giữ nguyên như cũ, không bị "nửa cũ nửa mới").
   * Phiên mở khẩn cấp đang có cũng bị xóa (chỉ có giá trị vài phút, không nằm trong file sao lưu).
   * Nhật ký gác cổng GIỮ NGUYÊN: đó là nhật ký của máy này, không phải dữ liệu học (DESIGN 5.10).
   * Đây là chỗ DUY NHẤT được ghi đè dòng đã chốt, vì người dùng chủ động chọn thay toàn bộ dữ liệu.
   */
  fun replaceAll(rules: List<AppRule>, settings: Map<String, String>, days: List<DayRow>, nowMs: Long) = inTransaction {
    val w = writableDatabase
    w.delete("app_rule", null, null)
    w.delete("setting", null, null)
    w.delete("day_log", null, null)
    w.delete("emergency_unlock", null, null)
    replaceRules(rules, nowMs)
    putSettings(settings)
    for (row in days) w.insertOrThrow("day_log", null, row.toValues())
  }

  // ===================== Nhật ký gác cổng (gatekeeper_log) =====================

  /** Ghi một dòng nhật ký (DESIGN 5.10), rồi xóa bớt để chỉ giữ 500 dòng mới nhất. */
  fun log(type: String, pkg: String?, detail: String?, atMs: Long = System.currentTimeMillis()) {
    val cv = ContentValues().apply {
      put("at_ms", atMs)
      put("type", type)
      if (pkg == null) putNull("package") else put("package", pkg)
      if (detail == null) putNull("detail") else put("detail", detail)
    }
    writableDatabase.insert("gatekeeper_log", null, cv)
    writableDatabase.execSQL(
      "DELETE FROM gatekeeper_log WHERE id NOT IN " +
        "(SELECT id FROM gatekeeper_log ORDER BY id DESC LIMIT $LOG_KEEP)",
    )
  }

  /** Các dòng nhật ký mới nhất trước, tối đa [limit] dòng (màn Nhật ký gác cổng). */
  fun logs(limit: Int): List<LogRow> =
    readableDatabase.rawQuery(
      "SELECT at_ms, type, package, detail FROM gatekeeper_log ORDER BY id DESC LIMIT ?",
      arrayOf(limit.toString()),
    ).use { c ->
      val out = ArrayList<LogRow>()
      while (c.moveToNext()) {
        out += LogRow(
          atMs = c.getLong(0),
          type = c.getString(1),
          packageName = if (c.isNull(2)) null else c.getString(2),
          detail = if (c.isNull(3)) null else c.getString(3),
        )
      }
      out
    }

  /** Thời điểm của dòng nhật ký mới nhất, hoặc null nếu nhật ký trống. */
  fun latestLogAt(): Long? =
    readableDatabase.rawQuery("SELECT MAX(at_ms) FROM gatekeeper_log", null).use { c ->
      if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
    }

  /** Xóa toàn bộ nhật ký gác cổng (nút "Xóa nhật ký"). Không đụng tới Sổ ngày hay quy tắc. */
  fun clearLog() {
    writableDatabase.delete("gatekeeper_log", null, null)
  }

  // ===================== Hàm phụ =====================

  private fun Cursor.str(col: String): String = getString(getColumnIndexOrThrow(col))
  private fun Cursor.int(col: String): Int = getInt(getColumnIndexOrThrow(col))

  private fun Cursor.toAppRule(): AppRule {
    val limitIdx = getColumnIndexOrThrow("daily_limit_min")
    return AppRule(
      packageName = str("package_name"),
      label = str("label"),
      type = str("type"),
      lockUntilKpi = int("lock_until_kpi") == 1,
      dailyLimitMin = if (isNull(limitIdx)) null else getInt(limitIdx),
    )
  }

  private fun Cursor.toDayRow() = DayRow(
    date = str("date"),
    baseMin = int("base_min"),
    targetMin = int("target_min"),
    studiedSec = getLong(getColumnIndexOrThrow("studied_sec")),
    emergencyUsed = int("emergency_used"),
    closed = int("closed") == 1,
  )

  private fun DayRow.toValues() = ContentValues().apply {
    put("date", date)
    put("base_min", baseMin)
    put("target_min", targetMin)
    put("studied_sec", studiedSec)
    put("emergency_used", emergencyUsed)
    put("closed", if (closed) 1 else 0)
  }

  companion object {
    private const val TAG = "LockIn"
    private const val DB_NAME = "lockin.db"
    const val VERSION = 1
    private const val LOG_KEEP = 500

    /** Cấu trúc phiên bản 1, đúng như DESIGN mục 6. KHÔNG sửa; muốn đổi thì thêm migration. */
    private val SCHEMA_V1 = listOf(
      """
      CREATE TABLE app_rule (
        package_name     TEXT PRIMARY KEY,
        label            TEXT NOT NULL,
        type             TEXT NOT NULL CHECK (type IN ('MANDATORY','RESTRICTED')),
        lock_until_kpi   INTEGER NOT NULL DEFAULT 1,
        daily_limit_min  INTEGER,
        updated_at       INTEGER NOT NULL
      )
      """,
      """
      CREATE TABLE setting (
        key   TEXT PRIMARY KEY,
        value TEXT NOT NULL
      )
      """,
      """
      CREATE TABLE day_log (
        date            TEXT PRIMARY KEY,
        base_min        INTEGER NOT NULL,
        target_min      INTEGER NOT NULL,
        studied_sec     INTEGER NOT NULL DEFAULT 0,
        emergency_used  INTEGER NOT NULL DEFAULT 0,
        closed          INTEGER NOT NULL DEFAULT 0
      )
      """,
      """
      CREATE TABLE emergency_unlock (
        package_name TEXT PRIMARY KEY,
        until_ms     INTEGER NOT NULL
      )
      """,
      """
      CREATE TABLE gatekeeper_log (
        id       INTEGER PRIMARY KEY AUTOINCREMENT,
        at_ms    INTEGER NOT NULL,
        type     TEXT NOT NULL,
        package  TEXT,
        detail   TEXT
      )
      """,
    ).map { it.trimIndent() }

    @Volatile private var instance: LockinDatabase? = null

    /**
     * Cả app chỉ dùng MỘT đối tượng Sổ (gác cổng, báo thức, giao diện đều dùng chung),
     * để không có 2 nơi cùng ghi một lúc.
     */
    fun get(context: Context): LockinDatabase =
      instance ?: synchronized(this) {
        instance ?: LockinDatabase(context.applicationContext).also { instance = it }
      }
  }
}
