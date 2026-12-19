import { router } from 'expo-router';
import { Image, StyleSheet, Text, View } from 'react-native';

import { Button, Card, Hint, Screen, ui } from '../components/ui';
import { LockinCore, type PermissionStatus } from '../lib/native';
import { allGranted, hasCritical, openPermission, PERMISSIONS, type PermissionKey } from '../lib/permissions';
import { useLockin } from '../lib/store';
import { COLORS } from '../lib/theme';
import { useBackup } from '../lib/useBackup';

// MÀN HƯỚNG DẪN CẤP QUYỀN (onboarding, DESIGN 8 và 9.2 bước 3–7).
// Tự mở khi thiếu quyền chính (lần đầu cài, cài lại app), hoặc mở từ tab Cài đặt.
// Mỗi bước hiện ✓ khi đã xong; LockIn đọc lại trạng thái mỗi khi bạn quay lại từ trang Cài đặt.

type Step = {
  title: string;
  /** Các dòng hướng dẫn (tên menu theo One UI 9 trên S24). */
  lines: string[];
  done: (p: PermissionStatus) => boolean;
  /** Bước không tự kiểm tra được (chỉ là lời nhắc). */
  manual?: boolean;
  button?: { text: string; onPress: () => void };
};

const info = (key: PermissionKey) => PERMISSIONS.find((p) => p.key === key)!;

const STEPS: Step[] = [
  {
    title: 'Mở khóa “cài đặt bị hạn chế”',
    lines: [
      'App cài từ file APK có thể bị Android chặn bật quyền ở bước 2 và 3 (công tắc mờ, ghi “Do chế độ Cài đặt hạn chế kiểm soát”).',
      'Làm: bấm nút ở bước 2, chạm vào công tắc mờ MỘT lần (Android báo “Cài đặt bị hạn chế”), quay lại đây.',
      'Rồi bấm nút dưới → ⋮ (góc trên bên phải) → “Cho phép cài đặt bị hạn chế” → xác nhận PIN/vân tay.',
      'Công tắc ở bước 2 và 3 không bị mờ thì bỏ qua bước này.',
    ],
    done: (p) => p.usageAccess && p.overlay,
    button: { text: 'Mở trang thông tin app', onPress: () => LockinCore.openSettings('appInfo') },
  },
  {
    title: info('usageAccess').name,
    lines: [info('usageAccess').why, info('usageAccess').how],
    done: (p) => p.usageAccess,
    button: { text: 'Mở cài đặt', onPress: () => openPermission('usageAccess') },
  },
  {
    title: info('overlay').name,
    lines: [
      info('overlay').why,
      'Cài đặt → Ứng dụng → LockIn → Hiển thị trên ứng dụng khác → BẬT.',
      'KHÔNG cần bật Trợ năng cho LockIn: app ngân hàng và app nhà nước sẽ từ chối chạy nếu bật.',
    ],
    done: (p) => p.overlay,
    button: { text: 'Mở cài đặt', onPress: () => openPermission('overlay') },
  },
  {
    title: info('notifications').name,
    lines: [info('notifications').why, info('notifications').how],
    done: (p) => p.notifications,
    button: { text: 'Cho phép thông báo', onPress: () => openPermission('notifications') },
  },
  {
    title: info('batteryUnrestricted').name,
    lines: [info('batteryUnrestricted').why, info('batteryUnrestricted').how],
    done: (p) => p.batteryUnrestricted,
    button: { text: 'Mở cài đặt pin', onPress: () => openPermission('batteryUnrestricted') },
  },
  {
    title: 'Samsung: “Ứng dụng không bao giờ ngủ”',
    lines: [
      'Riêng máy Samsung: Cài đặt → Chăm sóc thiết bị → Pin → Giới hạn sử dụng nền → Ứng dụng không bao giờ ngủ → thêm LockIn.',
      'LockIn không tự kiểm tra được bước này, nhớ làm bằng tay.',
    ],
    done: () => false,
    manual: true,
  },
  {
    title: info('exactAlarm').name,
    lines: [info('exactAlarm').why, info('exactAlarm').how],
    done: (p) => p.exactAlarm,
    button: { text: 'Mở trang thông tin app', onPress: () => openPermission('exactAlarm') },
  },
];

export default function OnboardingScreen() {
  const { perm, accent } = useLockin();
  const { busy, importFromFile } = useBackup();

  const leave = () => (router.canGoBack() ? router.back() : router.replace('/'));
  const current = perm ? STEPS.findIndex((s) => !s.manual && !s.done(perm)) : -1;
  const allOk = perm ? allGranted(perm) : false;

  return (
    <Screen title="Cấp quyền" right={<Image source={require('../../assets/logo.png')} style={styles.logo} />}>
      <Text style={styles.intro}>
        LockIn cần vài quyền để khóa app và nhắc học cả khi bạn không mở LockIn. Làm lần lượt từng bước; xong bước nào sẽ
        hiện ✓.
      </Text>

      {STEPS.map((s, i) => {
        const done = perm ? s.done(perm) : false;
        const isCurrent = i === current;
        return (
          <Card key={s.title} accent={isCurrent ? accent : undefined} style={done && styles.doneCard}>
            <View style={ui.row}>
              <View style={[styles.badge, done ? styles.badgeDone : isCurrent ? { backgroundColor: accent } : null]}>
                <Text style={[styles.badgeText, !done && !isCurrent && { color: COLORS.text }]}>{done ? '✓' : i + 1}</Text>
              </View>
              <Text style={[styles.stepTitle, done && { color: COLORS.green }]}>{s.title}</Text>
            </View>
            {!done &&
              s.lines.map((l) => (
                <Text key={l} style={styles.line}>
                  {l}
                </Text>
              ))}
            {done && <Hint color={COLORS.green}>Đã xong</Hint>}
            {!done && s.button && (
              <Button
                text={s.button.text}
                color={accent}
                kind={isCurrent ? 'primary' : 'dark'}
                small
                onPress={s.button.onPress}
                style={styles.stepButton}
              />
            )}
          </Card>
        );
      })}

      <Button
        text={allOk ? 'Xong ✓' : perm && hasCritical(perm) ? 'Xong (còn bước chưa làm)' : 'Để sau'}
        color={allOk ? COLORS.green : accent}
        onPress={leave}
      />
      <Card style={styles.restore}>
        <Text style={ui.label}>Vừa cài lại LockIn?</Text>
        <Hint>Nếu đã xuất file sao lưu trước khi gỡ, nhập lại để lấy lại Sổ ngày, streak, quy tắc app và cài đặt.</Hint>
        <Button text="Nhập từ file sao lưu…" kind="dark" small onPress={importFromFile} disabled={busy} style={styles.stepButton} />
      </Card>
    </Screen>
  );
}

const styles = StyleSheet.create({
  logo: { width: 48, height: 48 },
  intro: { color: COLORS.textSoft, fontSize: 15, marginBottom: 14, lineHeight: 21 },
  doneCard: { opacity: 0.75 },
  badge: { width: 28, height: 28, borderRadius: 14, backgroundColor: '#2A2A2A', alignItems: 'center', justifyContent: 'center' },
  badgeDone: { backgroundColor: COLORS.green },
  badgeText: { color: '#000000', fontWeight: '800', fontSize: 14 },
  stepTitle: { color: COLORS.text, fontSize: 17, fontWeight: '700', flex: 1 },
  line: { color: COLORS.textSoft, fontSize: 14, marginTop: 8, lineHeight: 20 },
  stepButton: { marginTop: 12, alignSelf: 'flex-start' },
  restore: { marginTop: 14 },
});
