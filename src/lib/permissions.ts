// Các quyền LockIn cần (DESIGN 9) và cách mở đúng trang để bật. Dùng chung cho màn Hướng dẫn
// (onboarding) và bảng quyền trong tab Cài đặt.

import { PermissionsAndroid, Platform } from 'react-native';

import { LockinCore, type PermissionStatus, type SettingsKind } from './native';

export type PermissionKey = keyof PermissionStatus;

export type PermissionInfo = {
  key: PermissionKey;
  name: string;
  /** Vì sao cần (hiện khi quyền chưa bật). */
  why: string;
  /** Bật ở đâu (DESIGN 9.2, tên menu theo One UI 9). */
  how: string;
  /** Thiếu quyền này thì LockIn không làm được việc chính (hiện cảnh báo đỏ). */
  critical: boolean;
};

export const PERMISSIONS: PermissionInfo[] = [
  {
    key: 'usageAccess',
    name: 'Truy cập dữ liệu sử dụng',
    why: 'Để biết bạn đã học bao lâu và đã dùng app giải trí bao lâu.',
    how: 'Trong danh sách, chọn LockIn → bật "Cấp quyền".',
    critical: true,
  },
  {
    key: 'overlay',
    name: 'Hiển thị trên ứng dụng khác',
    why: 'Để gác cổng hiện màn khóa khi bạn mở app bị giới hạn, kể cả khi LockIn đã tắt. LockIn không vẽ đè lên app nào.',
    how: 'Trong trang hiện ra, bật công tắc của LockIn.',
    critical: true,
  },
  {
    key: 'notifications',
    name: 'Thông báo',
    why: 'Để nhắc khi tới giờ mà chưa học đủ.',
    how: 'Bấm "Cho phép" ở hộp thoại hiện ra.',
    critical: false,
  },
  {
    key: 'batteryUnrestricted',
    name: 'Pin không hạn chế',
    why: 'Để Android không tắt gác cổng và báo thức khi máy ngủ.',
    how: 'Bấm "Cho phép" ở hộp thoại hiện ra (hoặc Pin → Không hạn chế).',
    critical: false,
  },
  {
    key: 'exactAlarm',
    name: 'Báo thức chính xác',
    why: 'Để nhắc đúng giờ.',
    how: 'Thường có sẵn. Nếu tắt: trang thông tin app → Báo thức và lời nhắc → bật.',
    critical: false,
  },
];

const SETTINGS_PAGE: Record<PermissionKey, SettingsKind> = {
  usageAccess: 'usage',
  overlay: 'overlay',
  notifications: 'notifications',
  batteryUnrestricted: 'battery',
  exactAlarm: 'appInfo',
};

/** Mở đúng chỗ để bật quyền [key]. */
export async function openPermission(key: PermissionKey): Promise<void> {
  if (key === 'notifications') return requestNotifications();
  LockinCore.openSettings(SETTINGS_PAGE[key]);
}

/**
 * Xin quyền thông báo. Android 13+ phải hỏi bằng hộp thoại của hệ thống. Đã từ chối 2 lần thì Android
 * không hỏi nữa: khi đó mở trang thông báo của LockIn để bật tay.
 */
async function requestNotifications(): Promise<void> {
  if (Platform.OS === 'android' && Platform.Version >= 33) {
    const r = await PermissionsAndroid.request(PermissionsAndroid.PERMISSIONS.POST_NOTIFICATIONS);
    if (r === PermissionsAndroid.RESULTS.GRANTED) {
      // Đã cho phép, nhưng kênh "Nhắc nhở học" có thể vẫn đang tắt: kiểm tra lại.
      const p = await LockinCore.getPermissionStatus();
      if (p.notifications) return;
    }
  }
  LockinCore.openSettings('notifications');
}

/** Đủ 2 quyền chính (đo thời gian + gác cổng) chưa. */
export function hasCritical(p: PermissionStatus): boolean {
  return PERMISSIONS.every((i) => !i.critical || p[i.key]);
}

export function allGranted(p: PermissionStatus): boolean {
  return PERMISSIONS.every((i) => p[i.key]);
}
