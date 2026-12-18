// Các thao tác sao lưu kèm hộp thoại xác nhận và thông báo kết quả.
// Dùng ở tab Cài đặt và ở màn Hướng dẫn (cài lại app xong thì nhập bản sao lưu ngay).

import { useState } from 'react';
import { Alert } from 'react-native';

import { pickBackupText, saveToDownloads, shareBackup } from './backup';
import { errorText } from './format';
import { importBlocked } from './guard';
import { LockinCore } from './native';
import { useLockin } from './store';

export function useBackup() {
  const { reloadAll, showToast, today, rules, guard } = useLockin();
  const [busy, setBusy] = useState(false);

  const run = async (work: () => Promise<void>) => {
    if (busy) return;
    setBusy(true);
    try {
      await work();
    } catch (e) {
      showToast(errorText(e), 'error');
    } finally {
      setBusy(false);
    }
  };

  const save = () =>
    run(async () => {
      const path = await saveToDownloads();
      showToast(`Đã lưu ✓ ${path}`);
    });

  const share = () => run(shareBackup);

  /** Chọn file → hỏi lại (vì thay TOÀN BỘ dữ liệu) → nhập → đọc lại mọi thứ. */
  const importFromFile = () => {
    // Bản 6 (DESIGN 5.12): báo ngay, không bắt chọn file rồi mới bị Kotlin từ chối.
    if (importBlocked(today, rules)) {
      showToast(
        `Chưa đủ mục tiêu hôm nay (còn thiếu ${guard.missingMin} phút): chưa thể nhập file sao lưu, vì nhập sẽ thay toàn bộ quy tắc app.`,
        'error',
      );
      return;
    }
    return run(async () => {
      const text = await pickBackupText();
      if (text == null) return;
      const ok = await new Promise<boolean>((resolve) =>
        Alert.alert(
          'Nhập bản sao lưu?',
          'Toàn bộ dữ liệu hiện tại (Sổ ngày, quy tắc app, cài đặt) sẽ bị THAY bằng dữ liệu trong file. Không hoàn tác được.',
          [
            { text: 'Hủy', style: 'cancel', onPress: () => resolve(false) },
            { text: 'Nhập', style: 'destructive', onPress: () => resolve(true) },
          ],
          { cancelable: true, onDismiss: () => resolve(false) },
        ),
      );
      if (!ok) return;
      await LockinCore.importData(text);
      await reloadAll();
      showToast('Đã nhập bản sao lưu ✓');
    });
  };

  return { busy, save, share, importFromFile };
}
