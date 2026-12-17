import { NativeModule, requireNativeModule } from 'expo';

import type {
  AppRule,
  BuildInfo,
  DayLog,
  GatekeeperLogEntry,
  GatekeeperStatus,
  InstalledApp,
  PermissionStatus,
  Settings,
  SettingsKind,
  Today,
} from './LockinCore.types';

// Chữ ký các hàm Kotlin trong LockinCoreModule.kt (DESIGN mục 7). Tên và kiểu phải khớp với Kotlin.
declare class LockinCoreModule extends NativeModule<{}> {
  getBuildInfo(): BuildInfo;

  // Quyền
  getPermissionStatus(): Promise<PermissionStatus>;
  openSettings(kind: SettingsKind): void;

  // App và quy tắc
  getInstalledApps(): Promise<InstalledApp[]>;
  getRules(): Promise<AppRule[]>;
  /** Thay TOÀN BỘ danh sách quy tắc; app không có trong danh sách trở về "Bình thường". */
  saveRules(rules: AppRule[]): Promise<void>;
  getSettings(): Promise<Settings>;
  /** Chỉ gửi các mục muốn đổi. Đổi mục tiêu gốc áp dụng ngay hôm nay; đổi trả nợ có hiệu lực từ ngày mai. */
  saveSettings(patch: Partial<Settings>): Promise<void>;

  // Dữ liệu ngày (mọi hàm đều chốt sổ trước khi trả kết quả)
  getToday(): Promise<Today>;
  /** Các ngày từ `from` đến `to` (dạng YYYY-MM-DD, tính cả 2 đầu), xếp theo ngày tăng dần. */
  getHistory(from: string, to: string): Promise<DayLog[]>;

  // Nhắc nhở
  /** Gửi thông báo thử ngay. Trả về false nếu thông báo của LockIn đang bị tắt. */
  sendTestNotification(): Promise<boolean>;

  // Nhật ký gác cổng (DESIGN 5.10)
  getGatekeeperStatus(): Promise<GatekeeperStatus>;
  /** Dòng mới nhất trước, tối đa `limit` dòng (mặc định 500). */
  getGatekeeperLog(limit?: number): Promise<GatekeeperLogEntry[]>;
  clearGatekeeperLog(): Promise<void>;
}

export default requireNativeModule<LockinCoreModule>('LockinCore');
