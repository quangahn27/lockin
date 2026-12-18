import { NativeModule, requireNativeModule } from 'expo';

import type {
  AppRule,
  BuildInfo,
  DayLog,
  EmergencyGrant,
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
  /**
   * Thay TOÀN BỘ danh sách quy tắc; app không có trong danh sách trở về "Bình thường".
   * Bản 6: chưa đủ mục tiêu hôm nay mà nới luật (ví dụ bỏ giới hạn TikTok) thì báo lỗi (DESIGN 5.12).
   */
  saveRules(rules: AppRule[]): Promise<void>;
  getSettings(): Promise<Settings>;
  /**
   * Chỉ gửi các mục muốn đổi. Đổi mục tiêu gốc áp dụng ngay hôm nay; đổi trả nợ có hiệu lực từ ngày mai.
   * Bản 6: chưa đủ mục tiêu hôm nay mà nới luật (hạ mục tiêu, dời giờ bắt đầu khóa muộn hơn...) thì báo lỗi.
   */
  saveSettings(patch: Partial<Settings>): Promise<void>;

  // Dữ liệu ngày (mọi hàm đều chốt sổ trước khi trả kết quả)
  getToday(): Promise<Today>;
  /** Các ngày từ `from` đến `to` (dạng YYYY-MM-DD, tính cả 2 đầu), xếp theo ngày tăng dần. */
  getHistory(from: string, to: string): Promise<DayLog[]>;

  // Hành động
  /**
   * Cấp phiên mở khẩn cấp cho app đang bị chặn rồi mở app đó (DESIGN 5.7). Đang trong phiên cũ, hoặc app
   * không còn bị khóa, thì mở app luôn mà không tốn lượt.
   */
  grantEmergencyUnlock(packageName: string): Promise<EmergencyGrant>;
  /** Mở một app theo package name. Báo lỗi nếu app đã bị gỡ. */
  launchApp(packageName: string): void;

  // Nhắc nhở
  /** Gửi thông báo thử ngay. Trả về false nếu thông báo của LockIn đang bị tắt. */
  sendTestNotification(): Promise<boolean>;

  // Nhật ký gác cổng (DESIGN 5.10)
  getGatekeeperStatus(): Promise<GatekeeperStatus>;
  /** Dòng mới nhất trước, tối đa `limit` dòng (mặc định 500). */
  getGatekeeperLog(limit?: number): Promise<GatekeeperLogEntry[]>;
  clearGatekeeperLog(): Promise<void>;

  // Sao lưu
  /** Toàn bộ dữ liệu học (cài đặt, quy tắc app, Sổ ngày) dạng chữ JSON, có schemaVersion. */
  exportData(): Promise<string>;
  /** Xuất rồi lưu thành file trong Download/LockIn. Trả về đường dẫn, ví dụ "Download/LockIn/lockin-backup-....json". */
  saveBackupToDownloads(fileName: string): Promise<string>;
  /**
   * Kiểm tra rồi thay TOÀN BỘ dữ liệu bằng bản sao lưu. Sai một chỗ là báo lỗi, dữ liệu giữ nguyên.
   * Bản 6: chưa đủ mục tiêu hôm nay thì chỉ nhập được khi chưa có app Giới hạn nào (DESIGN 5.12).
   */
  importData(json: string): Promise<void>;
}

export default requireNativeModule<LockinCoreModule>('LockinCore');
