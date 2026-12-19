// Kiểu dữ liệu trao đổi giữa TypeScript và Kotlin (DESIGN mục 7).
// Các Phase sau sẽ bổ sung dần cho đủ như DESIGN.

export type BuildInfo = { versionName: string; versionCode: number };

/** Trạng thái quyền (DESIGN 7, 9.2). */
export type PermissionStatus = {
  /** Truy cập dữ liệu sử dụng: để đo thời gian học. */
  usageAccess: boolean;
  /**
   * "Hiển thị trên ứng dụng khác": gác cổng mở được màn khóa từ nền (bản 8, thay cho Trợ năng,
   * vì app ngân hàng / app nhà nước từ chối chạy khi có app bật Trợ năng).
   */
  overlay: boolean;
  /** Thông báo được phép hiện (kể cả kênh "Nhắc nhở học" chưa bị tắt). */
  notifications: boolean;
  /** Pin "Không hạn chế" (không bị tối ưu pin). */
  batteryUnrestricted: boolean;
  /** Được hẹn báo thức chính xác. */
  exactAlarm: boolean;
};

/** Các trang Cài đặt mở được. */
export type SettingsKind = 'usage' | 'overlay' | 'notifications' | 'battery' | 'appInfo' | 'channel';

/** Trạng thái gác cổng ở đầu màn Nhật ký gác cổng (DESIGN 5.10). Thời điểm tính bằng mili giây. */
export type GatekeeperStatus = {
  /** Gác cổng chạy được: đủ quyền, và dịch vụ đang chạy (hoặc đang cố ý nghỉ, xem idle). */
  enabled: boolean;
  /** Gác cổng đang nghỉ vì chưa có app bị giới hạn nào (không phải bị tắt). */
  idle: boolean;
  /** Lần hoạt động gần nhất của gác cổng. */
  lastEventAt: number | null;
  /** Giờ của lần báo thức nhắc học kế tiếp (null = không có giờ nhắc nào). */
  nextReminderAt: number | null;
};

/** Một dòng nhật ký gác cổng. */
export type GatekeeperLogEntry = {
  atMs: number;
  /** SERVICE_START | SERVICE_STOP | BLOCK | ALLOW | ROLLOVER | REMINDER_SENT | REMINDER_SKIPPED | EMERGENCY | IMPORT | ERROR */
  type: string;
  package: string | null;
  detail: string | null;
};

export type InstalledApp = {
  packageName: string;
  label: string;
  /** Đường dẫn file PNG của icon (dạng file://...), dùng thẳng cho <Image source={{ uri }} />. */
  iconPath: string;
  isSystem: boolean;
};

export type AppType = 'MANDATORY' | 'RESTRICTED';

/** Quy tắc của một app. App "Bình thường" thì không có quy tắc nào. */
export type AppRule = {
  packageName: string;
  label: string;
  type: AppType;
  /** Chỉ dùng cho RESTRICTED: khóa đến khi đủ mục tiêu ngày. */
  lockUntilKpi: boolean;
  /** Chỉ dùng cho RESTRICTED: hạn mức phút mỗi ngày, null = không giới hạn. */
  dailyLimitMin: number | null;
};

export type Settings = {
  baseTargetMin: number;
  debtMode: boolean;
  reminderTimes: string[];
  emergencyPerDay: number;
  emergencyMinutes: number;
  commitmentText: string;
  /** null = dùng app bắt buộc đầu tiên. */
  primaryStudyApp: string | null;
  /**
   * Giờ bắt đầu khóa "HH:MM", mặc định "09:00" (DESIGN 5.11, bản 6). Từ 00:00 đến trước giờ này, app bị giới hạn
   * mở tự do và thời gian dùng không tính vào hạn mức. "00:00" = không có giờ tự do.
   */
  lockStartTime: string;
};

/** Hôm nay. Nợ, đạt/không đạt và số lần mở khẩn cấp còn lại đều do Kotlin tính ra, không lưu. */
export type Today = {
  date: string;
  baseMin: number;
  targetMin: number;
  debtMin: number;
  studiedSec: number;
  met: boolean;
  emergencyUsed: number;
  emergencyLeft: number;
  /**
   * Lần siết luật vừa làm còn được hoàn tác đến lúc này (mili giây), null = không có gì để hoàn tác (DESIGN 5.12).
   * Trong lúc này, đổi về trạng thái không lỏng hơn trước lần siết thì vẫn được dù chưa đủ mục tiêu.
   */
  undoUntilMs: number | null;
};

/** Một dòng trong Sổ ngày. */
export type DayLog = {
  date: string;
  baseMin: number;
  targetMin: number;
  studiedSec: number;
  emergencyUsed: number;
  closed: boolean;
};

/** Kết quả của grantEmergencyUnlock (DESIGN 5.7). ok = false thì app KHÔNG được mở. */
export type EmergencyGrant = {
  ok: boolean;
  /** NO_QUOTA: hết lượt hôm nay. NOT_RESTRICTED: app không thuộc nhóm bị giới hạn. */
  reason?: 'NO_QUOTA' | 'NOT_RESTRICTED';
  /** Hạn của phiên mở khẩn cấp (mili giây). null nếu app không còn bị khóa nên không cần phiên nào. */
  untilMs?: number | null;
};
