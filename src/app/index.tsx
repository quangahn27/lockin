import { useEffect, useMemo, useState } from 'react';
import {
  AppState,
  FlatList,
  Image,
  Pressable,
  StyleSheet,
  Switch,
  Text,
  TextInput,
  View,
} from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import {
  LockinCore,
  type AppRule,
  type DayLog,
  type InstalledApp,
  type Settings,
  type Today,
} from '../lib/native';

// GIAO DIỆN TẠM CHO PHASE 2: Hôm nay (mục tiêu + nợ), cài đặt mục tiêu gốc / trả nợ,
// Sổ 14 ngày gần nhất, chọn app học. Phase 6 sẽ thay bằng 4 tab hoàn chỉnh theo DESIGN mục 8.

const REFRESH_MS = 5000;
const HISTORY_DAYS = 14;
const ORANGE = '#FF8A00';
const GREEN = '#2ECC71';
const RED = '#FF5252';

export default function Phase2Screen() {
  const [usageAccess, setUsageAccess] = useState<boolean | null>(null);
  const [apps, setApps] = useState<InstalledApp[] | null>(null);
  const [rules, setRules] = useState<AppRule[]>([]);
  const [settings, setSettings] = useState<Settings | null>(null);
  const [today, setToday] = useState<Today | null>(null);
  const [history, setHistory] = useState<DayLog[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [query, setQuery] = useState('');
  const [active, setActive] = useState(AppState.currentState === 'active');
  // Tăng số này để bắt màn hình đọc lại Sổ ngay (sau khi lưu cài đặt hoặc quy tắc).
  const [reloadKey, setReloadKey] = useState(0);

  const build = useMemo(() => LockinCore.getBuildInfo(), []);

  // Theo dõi app đang mở trên màn hình hay đã chuyển sang app khác.
  useEffect(() => {
    const sub = AppState.addEventListener('change', (s) => setActive(s === 'active'));
    return () => sub.remove();
  }, []);

  // Mỗi lần quay lại LockIn (ví dụ vừa bật quyền trong Cài đặt) thì kiểm tra lại quyền.
  useEffect(() => {
    if (!active) return;
    LockinCore.getPermissionStatus()
      .then((s) => setUsageAccess(s.usageAccess))
      .catch((e) => setError(String(e)));
  }, [active]);

  // Danh sách app, quy tắc và cài đặt chỉ cần tải một lần.
  useEffect(() => {
    LockinCore.getInstalledApps()
      .then(setApps)
      .catch((e) => setError(String(e)));
    LockinCore.getRules()
      .then(setRules)
      .catch((e) => setError(String(e)));
    LockinCore.getSettings()
      .then(setSettings)
      .catch((e) => setError(String(e)));
  }, []);

  // Đang mở LockIn thì đọc Sổ ngay, rồi đọc lại mỗi 5 giây. Mỗi lần đọc, Kotlin tự chốt sổ nếu đã qua ngày.
  useEffect(() => {
    if (!active) return;
    let cancelled = false;
    const tick = () => {
      LockinCore.getToday()
        .then(async (t) => {
          const h = await LockinCore.getHistory(addDays(t.date, -(HISTORY_DAYS - 1)), t.date);
          if (cancelled) return;
          setToday(t);
          setHistory(h);
          setError(null);
        })
        .catch((e) => {
          if (!cancelled) setError(String(e));
        });
    };
    tick();
    const id = setInterval(tick, REFRESH_MS);
    return () => {
      cancelled = true;
      clearInterval(id);
    };
  }, [active, usageAccess, reloadKey]);

  const saveSettings = (patch: Partial<Settings>) => {
    LockinCore.saveSettings(patch)
      .then(() => LockinCore.getSettings())
      .then((s) => {
        setSettings(s);
        setReloadKey((k) => k + 1);
      })
      .catch((e) => setError(String(e)));
  };

  const mandatory = new Set(rules.filter((r) => r.type === 'MANDATORY').map((r) => r.packageName));

  const toggleMandatory = (app: InstalledApp, on: boolean) => {
    const others = rules.filter((r) => r.packageName !== app.packageName);
    const next: AppRule[] = on
      ? [
          ...others,
          {
            packageName: app.packageName,
            label: app.label,
            type: 'MANDATORY',
            lockUntilKpi: true,
            dailyLimitMin: null,
          },
        ]
      : others;
    setRules(next);
    LockinCore.saveRules(next)
      .then(() => setReloadKey((k) => k + 1))
      .catch((e) => {
        setError(String(e));
        LockinCore.getRules().then(setRules); // lưu lỗi thì hiện lại đúng dữ liệu trong Sổ
      });
  };

  const q = query.trim().toLowerCase();
  const shown = (apps ?? []).filter(
    (a) => !q || a.label.toLowerCase().includes(q) || a.packageName.toLowerCase().includes(q),
  );

  // Truyền phần đầu danh sách dưới dạng phần tử (không phải hàm component), để ô nhập liệu
  // không bị mất con trỏ mỗi khi màn hình vẽ lại.
  const header = (
    <View>
      <Text style={styles.title}>LockIn</Text>
      <Text style={styles.subtitle}>Phase 2 – Sổ, chốt sổ và nợ (giao diện tạm)</Text>

      {usageAccess === false && (
        <View style={[styles.card, styles.warnCard]}>
          <Text style={styles.cardTitle}>Cần quyền “Truy cập dữ liệu sử dụng”</Text>
          <Text style={styles.muted}>
            LockIn cần quyền này để biết bạn đã dùng app học bao lâu. Bật cho LockIn rồi quay lại
            đây.
          </Text>
          <Pressable style={styles.button} onPress={() => LockinCore.openSettings('usage')}>
            <Text style={styles.buttonText}>Mở cài đặt</Text>
          </Pressable>
        </View>
      )}

      <TodayCard today={today} appCount={mandatory.size} />
      {error && <Text style={styles.error}>{error}</Text>}

      {settings && (
        // key: lưu xong mục tiêu mới thì ô nhập hiện lại đúng giá trị đã lưu.
        <SettingsCard key={settings.baseTargetMin} settings={settings} onSave={saveSettings} />
      )}

      <HistoryCard days={history} />

      <Text style={styles.sectionTitle}>App học (Bắt buộc)</Text>
      <TextInput
        style={styles.input}
        placeholder="Tìm app…"
        placeholderTextColor="#666"
        value={query}
        onChangeText={setQuery}
        autoCorrect={false}
      />
      <Text style={[styles.muted, styles.listCount]}>
        {apps ? `${shown.length} app` : 'Đang tải danh sách app…'}
      </Text>
    </View>
  );

  return (
    <SafeAreaView style={styles.screen}>
      <FlatList
        data={shown}
        keyExtractor={(a) => a.packageName}
        ListHeaderComponent={header}
        ListFooterComponent={
          <Text style={[styles.muted, styles.footer]}>
            Bản build {build.versionName} ({build.versionCode})
          </Text>
        }
        keyboardShouldPersistTaps="handled"
        contentContainerStyle={styles.content}
        renderItem={({ item }) => {
          const on = mandatory.has(item.packageName);
          return (
            <View style={styles.appRow}>
              <Image source={{ uri: item.iconPath }} style={styles.icon} />
              <View style={styles.flex}>
                <Text style={styles.appLabel} numberOfLines={1}>
                  {item.label}
                </Text>
                <Text style={styles.appPkg} numberOfLines={1}>
                  {item.packageName}
                </Text>
              </View>
              <Text style={[styles.badge, on && styles.badgeOn]}>{on ? 'Bắt buộc' : 'Bình thường'}</Text>
              <Switch
                value={on}
                onValueChange={(v) => toggleMandatory(item, v)}
                trackColor={{ true: ORANGE, false: '#333' }}
                thumbColor="#FFFFFF"
                accessibilityLabel={`Bắt buộc ${item.label}`}
              />
            </View>
          );
        }}
      />
    </SafeAreaView>
  );
}

// ===================== Các thẻ =====================

function TodayCard({ today, appCount }: { today: Today | null; appCount: number }) {
  if (!today) {
    return (
      <View style={styles.card}>
        <Text style={styles.muted}>Đang đọc Sổ…</Text>
      </View>
    );
  }
  const color = today.met ? GREEN : ORANGE;
  const missingMin = Math.max(0, Math.ceil((today.targetMin * 60 - today.studiedSec) / 60));
  return (
    <View style={styles.card}>
      <Text style={styles.muted}>Hôm nay · {formatDate(today.date)}</Text>
      <Text style={[styles.big, { color }]}>{formatDuration(today.studiedSec)}</Text>
      <Text style={styles.label}>
        Mục tiêu {today.targetMin} phút
        {today.debtMin > 0 ? ` (gồm ${today.debtMin} phút nợ)` : ''}
      </Text>
      <Text style={[styles.status, { color }]}>
        {today.met ? 'Đã đủ mục tiêu ✓' : `Còn thiếu ${missingMin} phút`}
      </Text>
      <Text style={styles.hint}>
        Tổng: {today.studiedSec} giây · {appCount} app học
      </Text>
    </View>
  );
}

function SettingsCard({
  settings,
  onSave,
}: {
  settings: Settings;
  onSave: (patch: Partial<Settings>) => void;
}) {
  const [draft, setDraft] = useState(String(settings.baseTargetMin));
  const n = Number(draft);
  const valid = draft.trim() !== '' && Number.isInteger(n) && n >= 1 && n <= 1440;
  const dirty = valid && n !== settings.baseTargetMin;

  return (
    <View style={styles.card}>
      <Text style={styles.cardTitle}>Cài đặt</Text>

      <Text style={styles.label}>Mục tiêu gốc (phút mỗi ngày)</Text>
      <View style={styles.inlineRow}>
        <TextInput
          style={[styles.input, styles.flex]}
          keyboardType="number-pad"
          value={draft}
          onChangeText={setDraft}
          maxLength={4}
          accessibilityLabel="Mục tiêu gốc"
        />
        <Pressable
          style={[styles.smallButton, !dirty && styles.disabled]}
          disabled={!dirty}
          onPress={() => onSave({ baseTargetMin: n })}
          accessibilityLabel="Lưu mục tiêu gốc"
        >
          <Text style={styles.buttonText}>Lưu</Text>
        </Pressable>
      </View>
      <Text style={styles.hint}>
        {valid ? 'Áp dụng ngay cho hôm nay, phần nợ giữ nguyên.' : 'Nhập số nguyên từ 1 đến 1440.'}
      </Text>

      <View style={styles.switchRow}>
        <View style={styles.flex}>
          <Text style={styles.label}>Chế độ trả nợ</Text>
          <Text style={styles.hint}>Học thiếu hôm nay thì cộng vào mục tiêu ngày mai. Bật/tắt có hiệu lực từ ngày mai.</Text>
        </View>
        <Switch
          value={settings.debtMode}
          onValueChange={(v) => onSave({ debtMode: v })}
          trackColor={{ true: ORANGE, false: '#333' }}
          thumbColor="#FFFFFF"
          accessibilityLabel="Chế độ trả nợ"
        />
      </View>
    </View>
  );
}

function HistoryCard({ days }: { days: DayLog[] }) {
  const newestFirst = [...days].reverse();
  return (
    <View style={styles.card}>
      <Text style={styles.cardTitle}>Sổ ngày ({HISTORY_DAYS} ngày gần nhất)</Text>
      {newestFirst.length === 0 && <Text style={styles.muted}>Chưa có dữ liệu.</Text>}
      {newestFirst.map((d) => {
        const met = d.studiedSec >= d.targetMin * 60;
        const debt = d.targetMin - d.baseMin;
        const mark = !d.closed ? 'Đang tính' : met ? 'Đạt' : 'Không đạt';
        const color = !d.closed ? '#9E9E9E' : met ? GREEN : RED;
        return (
          <View
            key={d.date}
            style={styles.histRow}
            accessible
            // Nhãn đầy đủ để AI agent đọc được bằng adb khi tự kiểm tra trên máy ảo.
            accessibilityLabel={`ngày ${d.date} gốc ${d.baseMin} mục tiêu ${d.targetMin} học ${d.studiedSec} giây ${d.closed ? 'đã chốt' : 'chưa chốt'}`}
          >
            <Text style={styles.histDate}>{formatDate(d.date, false)}</Text>
            <Text style={styles.histValue}>
              {Math.floor(d.studiedSec / 60)}/{d.targetMin} phút{debt > 0 ? ` · nợ ${debt}` : ''}
            </Text>
            <Text style={[styles.histMark, { color }]}>{mark}</Text>
          </View>
        );
      })}
    </View>
  );
}

// ===================== Hàm phụ =====================

const pad = (n: number) => n.toString().padStart(2, '0');

/** 754 → "12 phút 34 giây"; 3725 → "1 giờ 02 phút 05 giây". */
function formatDuration(totalSec: number): string {
  const h = Math.floor(totalSec / 3600);
  const m = Math.floor((totalSec % 3600) / 60);
  const s = totalSec % 60;
  return h > 0 ? `${h} giờ ${pad(m)} phút ${pad(s)} giây` : `${m} phút ${pad(s)} giây`;
}

/** "2026-12-16" → "16/12/2026" (hoặc "16/12" nếu withYear = false). */
function formatDate(date: string, withYear = true): string {
  const [y, m, d] = date.split('-');
  return withYear ? `${d}/${m}/${y}` : `${d}/${m}`;
}

/** Cộng/trừ ngày trên chuỗi "YYYY-MM-DD" (theo lịch của máy). */
function addDays(date: string, n: number): string {
  const [y, m, d] = date.split('-').map(Number);
  const dt = new Date(y, m - 1, d + n);
  return `${dt.getFullYear()}-${pad(dt.getMonth() + 1)}-${pad(dt.getDate())}`;
}

const styles = StyleSheet.create({
  screen: { flex: 1, backgroundColor: '#000000' },
  content: { padding: 20, paddingBottom: 40 },
  flex: { flex: 1 },
  title: { color: ORANGE, fontSize: 40, fontWeight: '800' },
  subtitle: { color: '#9E9E9E', fontSize: 14, marginBottom: 16 },
  sectionTitle: { color: '#FFFFFF', fontSize: 17, fontWeight: '700', marginBottom: 8 },
  card: {
    backgroundColor: '#111111',
    borderRadius: 16,
    padding: 16,
    marginBottom: 16,
  },
  warnCard: { borderWidth: 1, borderColor: ORANGE },
  cardTitle: { color: '#FFFFFF', fontSize: 17, fontWeight: '700', marginBottom: 8 },
  label: { color: '#FFFFFF', fontSize: 15 },
  muted: { color: '#9E9E9E', fontSize: 13 },
  hint: { color: '#777777', fontSize: 12, marginTop: 4 },
  big: { fontSize: 34, fontWeight: '800', marginVertical: 4 },
  status: { fontSize: 16, fontWeight: '700', marginTop: 6 },
  error: { color: RED, fontSize: 13, marginBottom: 12 },
  button: {
    backgroundColor: ORANGE,
    borderRadius: 12,
    paddingVertical: 12,
    alignItems: 'center',
    marginTop: 12,
  },
  smallButton: {
    backgroundColor: ORANGE,
    borderRadius: 12,
    paddingHorizontal: 20,
    justifyContent: 'center',
    marginLeft: 10,
  },
  disabled: { opacity: 0.35 },
  buttonText: { color: '#000000', fontSize: 16, fontWeight: '700' },
  input: {
    backgroundColor: '#1C1C1C',
    color: '#FFFFFF',
    borderRadius: 12,
    paddingHorizontal: 14,
    paddingVertical: 10,
    fontSize: 16,
  },
  inlineRow: { flexDirection: 'row', marginTop: 8 },
  switchRow: { flexDirection: 'row', alignItems: 'center', marginTop: 18 },
  histRow: {
    flexDirection: 'row',
    alignItems: 'center',
    paddingVertical: 6,
    borderBottomWidth: StyleSheet.hairlineWidth,
    borderBottomColor: '#222222',
  },
  histDate: { color: '#FFFFFF', fontSize: 14, width: 60 },
  histValue: { color: '#CCCCCC', fontSize: 14, flex: 1 },
  histMark: { fontSize: 13, fontWeight: '700' },
  listCount: { marginTop: 8, marginBottom: 4 },
  appRow: {
    flexDirection: 'row',
    alignItems: 'center',
    paddingVertical: 10,
    borderBottomWidth: StyleSheet.hairlineWidth,
    borderBottomColor: '#222222',
  },
  icon: { width: 40, height: 40, borderRadius: 10, marginRight: 12 },
  appLabel: { color: '#FFFFFF', fontSize: 15 },
  appPkg: { color: '#666666', fontSize: 11 },
  badge: { color: '#666666', fontSize: 11, marginHorizontal: 6 },
  badgeOn: { color: ORANGE, fontWeight: '700' },
  footer: { textAlign: 'center', marginTop: 24 },
});
