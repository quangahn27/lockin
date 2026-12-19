package expo.modules.lockincore

import expo.modules.lockincore.UsageCalculator.Event
import expo.modules.lockincore.UsageCalculator.Type
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/**
 * Unit test cho UsageCalculator, chạy trên máy Mac (JVM), không cần điện thoại.
 * Lệnh chạy: cd android && ./gradlew :lockin-core:testDebugUnitTest
 *
 * Mỗi test dựng một "kịch bản" sự kiện giả rồi kiểm tra số mili giây tính ra.
 */
class UsageCalculatorTest {

  private val study = "com.example.study"   // đóng vai app học
  private val study2 = "com.example.study2"  // app học thứ hai
  private val other = "com.example.youtube"  // app KHÔNG phải app học
  private val vn = TimeZone.getTimeZone("Asia/Ho_Chi_Minh")

  // Một mốc thời gian bất kỳ làm gốc cho các test không liên quan đến ngày giờ thật.
  private val t0 = 1_800_000_000_000L
  private val sec = 1_000L
  private val min = 60 * sec
  private val hour = 60 * min

  private fun resumed(at: Long, pkg: String = study, cls: String = "Main") = Event(at, Type.RESUMED, pkg, cls)
  private fun paused(at: Long, pkg: String = study, cls: String = "Main") = Event(at, Type.PAUSED, pkg, cls)
  private fun stopped(at: Long, pkg: String = study, cls: String = "Main") = Event(at, Type.STOPPED, pkg, cls)
  private fun screenOff(at: Long) = Event(at, Type.SCREEN_OFF)
  private fun shutdown(at: Long) = Event(at, Type.SHUTDOWN)
  private fun startup(at: Long) = Event(at, Type.STARTUP)

  /** Giờ địa phương Việt Nam → mili giây. */
  private fun vnTime(y: Int, mo: Int, d: Int, h: Int, mi: Int): Long =
    Calendar.getInstance(vn).apply {
      clear()
      set(y, mo - 1, d, h, mi, 0)
    }.timeInMillis

  private fun studyMs(events: List<Event>, start: Long, end: Long, pkgs: Set<String> = setOf(study)) =
    UsageCalculator.compute(events, pkgs, start, end)

  @Test
  fun `mo app hoc dung 120 giay thi tinh dung 120 giay`() {
    val r = studyMs(listOf(resumed(t0), paused(t0 + 120 * sec)), t0 - hour, t0 + hour)
    assertEquals(120 * sec, r.perAppMs[study])
    assertEquals(120 * sec, r.totalMs)
  }

  @Test
  fun `hoc tu 23h50 den 00h20 thi chia 10 phut cho hom truoc va 20 phut cho hom sau`() {
    // Đây là ví dụ trong DESIGN 5.2.
    val start = vnTime(2026, 12, 15, 23, 50)
    val end = vnTime(2026, 12, 16, 0, 20)
    val events = listOf(resumed(start), paused(end))

    val day15Start = vnTime(2026, 12, 15, 0, 0)
    val day16Start = vnTime(2026, 12, 16, 0, 0)

    assertEquals(10 * min, studyMs(events, day15Start, day16Start).totalMs)
    assertEquals(20 * min, studyMs(events, day16Start, vnTime(2026, 12, 16, 9, 0)).totalMs)
  }

  @Test
  fun `app van dang mo thi tinh den bay gio`() {
    val now = t0 + 5 * min
    assertEquals(5 * min, studyMs(listOf(resumed(t0)), t0 - hour, now).totalMs)
  }

  @Test
  fun `tat man hinh thi dung bam gio ngay luc tat`() {
    // Thực tế Android ghi PAUSED ngay sau khi tắt màn hình; không được tính thêm khoảng đó.
    val events = listOf(resumed(t0), screenOff(t0 + 60 * sec), paused(t0 + 61 * sec))
    assertEquals(60 * sec, studyMs(events, t0 - hour, t0 + hour).totalMs)
  }

  @Test
  fun `tat man hinh roi mo lai app thi cong ca hai lan`() {
    val events = listOf(
      resumed(t0), screenOff(t0 + 60 * sec), paused(t0 + 61 * sec),
      resumed(t0 + 10 * min), paused(t0 + 10 * min + 30 * sec),
    )
    assertEquals(90 * sec, studyMs(events, t0 - hour, t0 + hour).totalMs)
  }

  @Test
  fun `hai man hinh cua cung mot app chong len nhau thi khong tinh trung`() {
    val events = listOf(
      resumed(t0, cls = "A"),
      resumed(t0 + 10 * sec, cls = "B"), // hộp thoại B nằm đè lên A
      paused(t0 + 20 * sec, cls = "A"),
      paused(t0 + 60 * sec, cls = "B"),
    )
    assertEquals(60 * sec, studyMs(events, t0 - hour, t0 + hour).totalMs)
  }

  @Test
  fun `PAUSED mo coi thi tinh tu dau khoang`() {
    // App đã mở từ trước khi có dữ liệu; sự kiện đầu tiên ta thấy là "đóng".
    val windowStart = t0
    val events = listOf(paused(windowStart + 30 * min))
    assertEquals(30 * min, studyMs(events, windowStart, windowStart + hour).totalMs)
  }

  @Test
  fun `dong mot man hinh von khong mo thi bo qua`() {
    val events = listOf(
      resumed(t0, cls = "A"),
      paused(t0 + 10 * sec, cls = "B"), // sự kiện thừa, B chưa từng mở
      paused(t0 + 30 * sec, cls = "A"),
    )
    assertEquals(30 * sec, studyMs(events, t0 - hour, t0 + hour).totalMs)
  }

  @Test
  fun `thieu PAUSED nhung co STOPPED thi van dung bam gio`() {
    val events = listOf(resumed(t0), stopped(t0 + 40 * sec))
    assertEquals(40 * sec, studyMs(events, t0 - hour, t0 + hour).totalMs)
  }

  @Test
  fun `app khong phai app hoc thi khong duoc tinh`() {
    val events = listOf(
      resumed(t0, pkg = other), paused(t0 + 5 * min, pkg = other),
      resumed(t0 + 5 * min), paused(t0 + 6 * min),
    )
    val r = studyMs(events, t0 - hour, t0 + hour)
    assertEquals(1 * min, r.totalMs)
    assertEquals(null, r.perAppMs[other])
  }

  @Test
  fun `tat may dang hoang thi dung bam gio luc tat`() {
    val events = listOf(resumed(t0), shutdown(t0 + 100 * sec), startup(t0 + 2 * hour))
    assertEquals(100 * sec, studyMs(events, t0 - hour, t0 + 3 * hour).totalMs)
  }

  @Test
  fun `sap nguon khong ghi tat may thi chi tinh den su kien cuoi cung truoc do`() {
    // Không có SHUTDOWN, máy bật lại sau 1 giờ. Tính "thận trọng": chỉ đến sự kiện cuối cùng biết chắc.
    val events = listOf(
      resumed(t0),
      resumed(t0 + 5 * sec, pkg = other, cls = "X"), // sự kiện cuối cùng trước khi máy chết
      startup(t0 + hour),
    )
    assertEquals(5 * sec, studyMs(events, t0 - hour, t0 + 2 * hour).totalMs)
  }

  @Test
  fun `nhieu phien trong ngay thi cong lai`() {
    val events = listOf(
      resumed(t0), paused(t0 + 30 * sec),
      resumed(t0 + 10 * min), paused(t0 + 10 * min + 45 * sec),
    )
    assertEquals(75 * sec, studyMs(events, t0 - hour, t0 + hour).totalMs)
  }

  @Test
  fun `chia doi man hinh hai app hoc thi tong chi tinh mot lan`() {
    val events = listOf(
      resumed(t0, pkg = study), resumed(t0 + 50 * sec, pkg = study2),
      paused(t0 + 100 * sec, pkg = study), paused(t0 + 150 * sec, pkg = study2),
    )
    val r = studyMs(events, t0 - hour, t0 + hour, setOf(study, study2))
    assertEquals(100 * sec, r.perAppMs[study])
    assertEquals(100 * sec, r.perAppMs[study2])
    assertEquals(150 * sec, r.totalMs) // không phải 200
  }

  @Test
  fun `phien nam hoan toan truoc 00h00 thi khong tinh cho hom nay`() {
    // Dữ liệu lấy dư 2 giờ trước 00:00 (DESIGN 5.2); phần đó phải bị cắt bỏ.
    val dayStart = t0
    val events = listOf(resumed(dayStart - 90 * min), paused(dayStart - 60 * min))
    assertEquals(0L, studyMs(events, dayStart, dayStart + hour).totalMs)
  }

  @Test
  fun `khong co su kien nao thi bang 0`() {
    val r = studyMs(emptyList(), t0, t0 + hour)
    assertEquals(0L, r.totalMs)
    assertEquals(0L, r.perAppMs[study])
  }

  // ---------- foregroundPackage: app nào đang ở trên màn hình (gác cổng dùng) ----------

  private val dialog = "com.google.android.permissioncontroller" // lớp phủ: hộp thoại xin quyền
  private val launcher = "com.google.android.apps.nexuslauncher"

  @Test
  fun `app tren man hinh la app duoc mo len gan nhat`() {
    val events = listOf(resumed(t0, study), paused(t0 + min, study), resumed(t0 + min, other))
    assertEquals(other, UsageCalculator.foregroundPackage(events, setOf(dialog)))
  }

  @Test
  fun `hop thoai xin quyen nam tren YouTube thi van tinh la YouTube`() {
    // YouTube mở → bị màn khóa che → YouTube tự mở lại màn chính → hiện hộp thoại xin quyền.
    val events = listOf(
      resumed(t0, other, "Shell"),
      paused(t0 + 1 * sec, other, "Shell"),
      resumed(t0 + 1 * sec, "com.finalstyle.lockin", "LockActivity"),
      paused(t0 + 3 * sec, "com.finalstyle.lockin", "LockActivity"),
      resumed(t0 + 3 * sec, other, "InternalMainActivity"),
      paused(t0 + 8 * sec, other, "InternalMainActivity"),
      resumed(t0 + 8 * sec, dialog, "GrantPermissionsActivity"),
    )
    assertEquals(other, UsageCalculator.foregroundPackage(events, setOf(dialog)))
  }

  @Test
  fun `ve man hinh chinh thi app tren man hinh la launcher`() {
    val events = listOf(resumed(t0, other), paused(t0 + min, other), resumed(t0 + min, launcher))
    assertEquals(launcher, UsageCalculator.foregroundPackage(events, emptySet()))
  }

  @Test
  fun `tat man hinh thi khong con app nao tren man hinh`() {
    val events = listOf(resumed(t0, other), screenOff(t0 + min))
    assertEquals(null, UsageCalculator.foregroundPackage(events, emptySet()))
  }

  @Test
  fun `khong co su kien nao thi khong biet`() {
    assertEquals(null, UsageCalculator.foregroundPackage(emptyList(), emptySet()))
  }

  // ---------- advanceForeground (bản 8): đọc từng đoạn nhỏ, nối tiếp kết quả cũ ----------

  @Test
  fun `doan moi khong co su kien thi van la app cu`() {
    assertEquals(other, UsageCalculator.advanceForeground(other, emptyList(), emptySet()))
  }

  @Test
  fun `doan moi co app moi duoc mo len thi doi sang app do`() {
    val events = listOf(paused(t0, study), resumed(t0, other))
    assertEquals(other, UsageCalculator.advanceForeground(study, events, emptySet()))
  }

  @Test
  fun `doan moi chi co lop phu thi van la app cu`() {
    val events = listOf(paused(t0, other), resumed(t0, dialog))
    assertEquals(other, UsageCalculator.advanceForeground(other, events, setOf(dialog)))
  }

  @Test
  fun `doc chong len doan cu van ra dung ket qua`() {
    // Lần trước đã đọc tới t0 + 2 giây (ra "other"). Lần này đọc từ t0 (chồng 2 giây), có thêm launcher.
    val first = listOf(resumed(t0, study), paused(t0 + sec, study), resumed(t0 + sec, other))
    val before = UsageCalculator.advanceForeground(null, first, emptySet())
    val overlap = first.drop(1) + listOf(paused(t0 + 3 * sec, other), resumed(t0 + 3 * sec, launcher))
    assertEquals(launcher, UsageCalculator.advanceForeground(before, overlap, emptySet()))
    // Không có gì mới sau đoạn chồng: giữ nguyên.
    assertEquals(other, UsageCalculator.advanceForeground(before, first.drop(1), emptySet()))
  }

  @Test
  fun `tat man hinh trong doan moi thi khong con app nao`() {
    assertEquals(null, UsageCalculator.advanceForeground(other, listOf(screenOff(t0)), emptySet()))
  }
}
