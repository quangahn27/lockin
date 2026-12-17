// Sao lưu dữ liệu ra file JSON và nhập lại (DESIGN 7, Phase 7).
// Kotlin tạo / kiểm tra nội dung JSON (exportData / importData) và lưu file vào Download/LockIn.
// File này lo phần còn lại: chia sẻ sang app khác (Drive, Quick Share...), chọn file để nhập.

import { File, Paths } from 'expo-file-system';
import * as Sharing from 'expo-sharing';

import { pad } from './format';
import { LockinCore } from './native';

/** Tên file sao lưu, ví dụ lockin-backup-2026-12-17-1430.json (có giờ để không ghi đè bản cũ). */
export function backupFileName(now = new Date()): string {
  const date = `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}`;
  return `lockin-backup-${date}-${pad(now.getHours())}${pad(now.getMinutes())}.json`;
}

/** Người dùng bấm "Hủy" ở màn chọn file của Android. */
function isCancel(e: unknown): boolean {
  return String(e instanceof Error ? e.message : e).toLowerCase().includes('cancel');
}

/**
 * Lưu bản sao lưu vào thư mục Download/LockIn của máy (một chạm, không cần chọn thư mục).
 * Trả về đường dẫn file, ví dụ "Download/LockIn/lockin-backup-2026-12-17-1430.json".
 */
export function saveToDownloads(): Promise<string> {
  return LockinCore.saveBackupToDownloads(backupFileName());
}

/** Chia sẻ bản sao lưu sang app khác (Google Drive, Quick Share, Gmail...). */
export async function shareBackup(): Promise<void> {
  const json = await LockinCore.exportData();
  const file = new File(Paths.cache, backupFileName());
  if (file.exists) file.delete();
  file.create();
  file.write(json);
  await Sharing.shareAsync(file.uri, { mimeType: 'application/json', dialogTitle: 'Lưu bản sao lưu LockIn' });
}

/** Chọn file sao lưu rồi đọc nội dung. Trả về null nếu người dùng bấm Hủy. */
export async function pickBackupText(): Promise<string | null> {
  try {
    // Cho chọn mọi loại file: file .json tải về đôi khi được Android ghi nhận là "file lạ".
    // Nội dung sai thì Kotlin sẽ từ chối và báo lý do.
    const picked = await File.pickFileAsync({ mimeTypes: '*/*' });
    if (picked.canceled) return null;
    return await picked.result.text();
  } catch (e) {
    if (isCancel(e)) return null;
    throw e;
  }
}
