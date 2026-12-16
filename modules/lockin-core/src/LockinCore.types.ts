// Kiểu dữ liệu trao đổi giữa TypeScript và Kotlin (DESIGN mục 7).
// Các Phase sau sẽ bổ sung dần cho đủ như DESIGN.

export type BuildInfo = { versionName: string; versionCode: number };

/** Phase 1 mới có quyền Truy cập dữ liệu sử dụng; các quyền khác thêm ở Phase sau. */
export type PermissionStatus = { usageAccess: boolean };

/** Các trang Cài đặt mở được. Hiện mới có 'usage'. */
export type SettingsKind = 'usage';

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
