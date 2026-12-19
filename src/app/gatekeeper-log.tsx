import { router } from 'expo-router';
import { useCallback, useEffect, useState } from 'react';
import { Alert, AppState, FlatList, Pressable, StyleSheet, Text, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { LockinCore, type GatekeeperLogEntry, type GatekeeperStatus } from '../lib/native';

// MÀN NHẬT KÝ GÁC CỔNG (DESIGN 5.10, bản đơn giản cho mốc A).
// Mục đích: trên S24 không dùng adb, nên khi có lỗi chỉ cần mở màn này, chụp màn hình và gửi cho AI agent.
// Đầu màn hình: gác cổng đang bật hay đã tắt, lần hoạt động gần nhất, lần nhắc kế tiếp.
// Bên dưới: các dòng nhật ký, mới nhất ở trên.

const ORANGE = '#FF8A00';
const GREEN = '#2ECC71';
const RED = '#FF5252';
const REFRESH_MS = 5000;

/** Màu cho từng loại dòng nhật ký, để chụp màn hình nhìn là thấy ngay. */
const TYPE_COLOR: Record<string, string> = {
  BLOCK: ORANGE,
  ALLOW: GREEN,
  SERVICE_START: '#4FC3F7',
  SERVICE_STOP: RED,
  ERROR: RED,
  ROLLOVER: '#B39DDB',
  REMINDER_SENT: '#FFD54F',
  REMINDER_SKIPPED: '#9E9E9E',
  EMERGENCY: '#F06292',
  IMPORT: '#80CBC4',
};

export default function GatekeeperLogScreen() {
  const [status, setStatus] = useState<GatekeeperStatus | null>(null);
  const [rows, setRows] = useState<GatekeeperLogEntry[]>([]);
  const [error, setError] = useState<string | null>(null);
  // Thời điểm đọc nhật ký lần cuối: in lên màn hình để ảnh chụp cho biết "bây giờ" là mấy giờ.
  const [loadedAt, setLoadedAt] = useState<number | null>(null);
  const [active, setActive] = useState(AppState.currentState === 'active');

  useEffect(() => {
    const sub = AppState.addEventListener('change', (s) => setActive(s === 'active'));
    return () => sub.remove();
  }, []);

  const load = useCallback(() => {
    Promise.all([LockinCore.getGatekeeperStatus(), LockinCore.getGatekeeperLog(500)])
      .then(([st, log]) => {
        setStatus(st);
        setRows(log);
        setLoadedAt(Date.now());
        setError(null);
      })
      .catch((e) => setError(String(e)));
  }, []);

  // Đang mở màn này thì tự đọc lại mỗi 5 giây.
  useEffect(() => {
    if (!active) return;
    load();
    const id = setInterval(load, REFRESH_MS);
    return () => clearInterval(id);
  }, [active, load]);

  const clear = () =>
    Alert.alert('Xóa nhật ký?', 'Chỉ xóa nhật ký gác cổng. Sổ ngày và quy tắc app giữ nguyên.', [
      { text: 'Hủy', style: 'cancel' },
      {
        text: 'Xóa',
        style: 'destructive',
        onPress: () => LockinCore.clearGatekeeperLog().then(load).catch((e) => setError(String(e))),
      },
    ]);

  const header = (
    <View>
      <Pressable onPress={() => router.back()} accessibilityLabel="Quay lại" style={styles.back}>
        <Text style={styles.backText}>‹ Quay lại</Text>
      </Pressable>
      <Text style={styles.title}>Nhật ký gác cổng</Text>

      <View style={[styles.card, status && !status.enabled && styles.badCard]}>
        {status ? (
          <>
            <Text style={[styles.state, { color: status.enabled ? GREEN : RED }]}>
              {!status.enabled
                ? 'Gác cổng đã bị TẮT ✗'
                : status.idle
                  ? 'Gác cổng đang nghỉ: chưa có app bị giới hạn'
                  : 'Gác cổng đang BẬT ✓'}
            </Text>
            {!status.enabled && (
              <Pressable style={styles.button} onPress={() => router.push('/onboarding')}>
                <Text style={styles.buttonText}>Xem quyền còn thiếu</Text>
              </Pressable>
            )}
            <Text style={styles.line}>
              Hoạt động gần nhất: {status.lastEventAt ? formatFull(status.lastEventAt) : 'chưa có'}
            </Text>
            <Text style={styles.line}>
              Lần nhắc kế tiếp: {status.nextReminderAt ? formatFull(status.nextReminderAt) : 'không có giờ nhắc'}
            </Text>
            {loadedAt && <Text style={styles.line}>Đọc lúc: {formatFull(loadedAt)}</Text>}
          </>
        ) : (
          <Text style={styles.muted}>Đang đọc…</Text>
        )}
      </View>
      {error && <Text style={styles.error}>{error}</Text>}

      <View style={styles.toolbar}>
        <Text style={styles.muted}>{rows.length} dòng (giữ tối đa 500)</Text>
        <Pressable onPress={clear} accessibilityLabel="Xóa nhật ký" style={styles.clear}>
          <Text style={styles.clearText}>Xóa nhật ký</Text>
        </Pressable>
      </View>
    </View>
  );

  return (
    <SafeAreaView style={styles.screen}>
      <FlatList
        data={rows}
        keyExtractor={(r, i) => `${r.atMs}-${i}`}
        ListHeaderComponent={header}
        ListEmptyComponent={<Text style={styles.muted}>Nhật ký trống.</Text>}
        contentContainerStyle={styles.content}
        renderItem={({ item }) => (
          <View style={styles.row}>
            <Text style={styles.time}>{formatFull(item.atMs)}</Text>
            <View style={styles.flex}>
              <Text style={[styles.type, { color: TYPE_COLOR[item.type] ?? '#FFFFFF' }]}>
                {item.type}
                {item.package ? <Text style={styles.pkg}>  {shortPkg(item.package)}</Text> : null}
              </Text>
              {item.detail ? <Text style={styles.detail}>{item.detail}</Text> : null}
            </View>
          </View>
        )}
      />
    </SafeAreaView>
  );
}

const pad = (n: number) => n.toString().padStart(2, '0');

/** Mili giây → "16/12 21:44:15". Có giây để so khớp với lời kể "lúc mấy giờ" khi tìm lỗi. */
function formatFull(ms: number): string {
  const d = new Date(ms);
  return `${pad(d.getDate())}/${pad(d.getMonth() + 1)} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
}

/** "com.google.android.youtube" → "youtube": gọn cho ảnh chụp màn hình. */
function shortPkg(pkg: string): string {
  const parts = pkg.split('.');
  return parts[parts.length - 1] ?? pkg;
}

const styles = StyleSheet.create({
  screen: { flex: 1, backgroundColor: '#000000' },
  content: { padding: 16, paddingBottom: 40 },
  flex: { flex: 1 },
  back: { paddingVertical: 6 },
  backText: { color: ORANGE, fontSize: 16 },
  title: { color: '#FFFFFF', fontSize: 26, fontWeight: '800', marginVertical: 8 },
  card: { backgroundColor: '#111111', borderRadius: 16, padding: 14, marginBottom: 12 },
  badCard: { borderWidth: 1, borderColor: RED },
  state: { fontSize: 18, fontWeight: '800', marginBottom: 6 },
  line: { color: '#DDDDDD', fontSize: 14, marginTop: 4 },
  muted: { color: '#9E9E9E', fontSize: 13 },
  error: { color: RED, fontSize: 13, marginBottom: 8 },
  button: { backgroundColor: ORANGE, borderRadius: 12, paddingVertical: 10, alignItems: 'center', marginVertical: 8 },
  buttonText: { color: '#000000', fontSize: 15, fontWeight: '700' },
  toolbar: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', marginBottom: 6 },
  clear: { paddingVertical: 6, paddingHorizontal: 10 },
  clearText: { color: RED, fontSize: 14, fontWeight: '600' },
  row: {
    flexDirection: 'row',
    paddingVertical: 7,
    borderBottomWidth: StyleSheet.hairlineWidth,
    borderBottomColor: '#222222',
  },
  time: { color: '#9E9E9E', fontSize: 12, width: 104, fontVariant: ['tabular-nums'] },
  type: { fontSize: 13, fontWeight: '700' },
  pkg: { color: '#BBBBBB', fontWeight: '400' },
  detail: { color: '#DDDDDD', fontSize: 13, marginTop: 2 },
});
