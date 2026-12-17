import { Link } from 'expo-router';
import { useCallback, useEffect, useMemo, useState } from 'react';
import {
  AppState,
  FlatList,
  Image,
  PermissionsAndroid,
  Platform,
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
  type AppType,
  type DayLog,
  type GatekeeperStatus,
  type InstalledApp,
  type PermissionStatus,
  type Settings,
  type Today,
} from '../lib/native';

// GIAO DIỆN TẠM CHO PHASE 4: quyền, Hôm nay (mục tiêu + nợ), cài đặt mục tiêu gốc / trả nợ,
// giờ nhắc + thông báo thử + lối vào Nhật ký gác cổng, Sổ 14 ngày gần nhất, gán app Bắt buộc / Bị giới hạn.
// Phase 6 sẽ thay bằng 4 tab theo DESIGN mục 8.

/** "Bình thường" = không có quy tắc nào trong Sổ. */
type Kind = 'NORMAL' | AppType;

const REFRESH_MS = 5000;
const HISTORY_DAYS = 14;
const ORANGE = '#FF8A00';
const GREEN = '#2ECC71';
const RED = '#FF5252';

export default function HomeScreen() {
  const [perm, setPerm] = useState<PermissionStatus | null>(null);
  const [apps, setApps] = useState<InstalledApp[] | null>(null);
  const [rules, setRules] = useState<AppRule[]>([]);
  const [settings, setSettings] = useState<Settings | null>(null);
  const [today, setToday] = useState<Today | null>(null);
  const [history, setHistory] = useState<DayLog[]>([]);
  const [status, setStatus] = useState<GatekeeperStatus | null>(null);
  // Hai loại lỗi tách riêng: lỗi đọc Sổ (tự hết khi đọc lại được) và lỗi khi lưu (giữ đến lần lưu sau),
  // để lỗi khi lưu không bị lần làm mới 5 giây xóa mất.
  const [readError, setReadError] = useState<string | null>(null);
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

  const refreshPerm = useCallback(() => {
    LockinCore.getPermissionStatus()
      .then(setPerm)
      .catch((e) => setError(String(e)));
  }, []);

  // Mỗi lần quay lại LockIn (ví dụ vừa bật quyền trong Cài đặt) thì kiểm tra lại quyền.
  useEffect(() => {
    if (active) refreshPerm();
  }, [active, refreshPerm]);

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
          const st = await LockinCore.getGatekeeperStatus();
          if (cancelled) return;
          setToday(t);
          setHistory(h);
          setStatus(st);
          setReadError(null);
        })
        .catch((e) => {
          if (!cancelled) setReadError(String(e));
        });
    };
    tick();
    const id = setInterval(tick, REFRESH_MS);
    return () => {
      cancelled = true;
      clearInterval(id);
    };
  }, [active, perm?.usageAccess, reloadKey]);

  const saveSettings = (patch: Partial<Settings>) => {
    LockinCore.saveSettings(patch)
      .then(() => LockinCore.getSettings())
      .then((s) => {
        setSettings(s);
        setError(null);
        setReloadKey((k) => k + 1);
      })
      .catch((e) => setError(String(e)));
  };

  const ruleOf = new Map(rules.map((r) => [r.packageName, r]));
  const mandatoryCount = rules.filter((r) => r.type === 'MANDATORY').length;

  // Lưu TOÀN BỘ danh sách quy tắc. Lưu lỗi (ví dụ giới hạn app Cài đặt) thì đọc lại đúng dữ liệu trong Sổ.
  const saveRules = (next: AppRule[]) => {
    setRules(next);
    LockinCore.saveRules(next)
      .then(() => {
        setError(null);
        setReloadKey((k) => k + 1);
      })
      .catch((e) => {
        setError(String(e));
        LockinCore.getRules().then(setRules);
      });
  };

  const setKind = (app: InstalledApp, kind: Kind) => {
    const others = rules.filter((r) => r.packageName !== app.packageName);
    if (kind === 'NORMAL') return saveRules(others);
    const old = ruleOf.get(app.packageName);
    saveRules([
      ...others,
      {
        packageName: app.packageName,
        label: app.label,
        type: kind,
        lockUntilKpi: old?.lockUntilKpi ?? true,
        dailyLimitMin: kind === 'RESTRICTED' ? (old?.dailyLimitMin ?? null) : null,
      },
    ]);
  };

  const patchRule = (pkg: string, patch: Partial<AppRule>) =>
    saveRules(rules.map((r) => (r.packageName === pkg ? { ...r, ...patch } : r)));

  const q = query.trim().toLowerCase();
  const shown = (apps ?? []).filter(
    (a) => !q || a.label.toLowerCase().includes(q) || a.packageName.toLowerCase().includes(q),
  );

  // Truyền phần đầu danh sách dưới dạng phần tử (không phải hàm component), để ô nhập liệu
  // không bị mất con trỏ mỗi khi màn hình vẽ lại.
  const header = (
    <View>
      <Text style={styles.title}>LockIn</Text>
      <Text style={styles.subtitle}>Phase 5 – Mở khẩn cấp (giao diện tạm)</Text>

      {perm && <PermissionCard perm={perm} onChanged={refreshPerm} />}

      <TodayCard today={today} appCount={mandatoryCount} />
      {readError && <Text style={styles.error}>{readError}</Text>}
      {error && <Text style={styles.error}>{error}</Text>}

      {settings && (
        // key: lưu xong mục tiêu mới thì ô nhập hiện lại đúng giá trị đã lưu.
        <SettingsCard key={settings.baseTargetMin} settings={settings} onSave={saveSettings} />
      )}

      {settings && (
        // key: lưu xong câu cam kết thì ô nhập hiện lại đúng câu đã lưu (đã bỏ khoảng trắng đầu/cuối).
        <EmergencyCard key={settings.commitmentText} settings={settings} today={today} onSave={saveSettings} />
      )}

      {settings && (
        <ReminderCard
          times={settings.reminderTimes}
          nextAt={status?.nextReminderAt ?? null}
          onSave={(reminderTimes) => saveSettings({ reminderTimes })}
          onError={setError}
        />
      )}

      <HistoryCard days={history} />

      <Text style={styles.sectionTitle}>App: Bắt buộc / Bị giới hạn</Text>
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
          const rule = ruleOf.get(item.packageName);
          return (
            <AppRow
              // key theo hạn mức đã lưu: lưu xong thì ô nhập hiện lại đúng giá trị trong Sổ.
              key={`${item.packageName}:${rule?.dailyLimitMin ?? ''}`}
              app={item}
              rule={rule}
              onKind={(k) => setKind(item, k)}
              onPatch={(p) => patchRule(item.packageName, p)}
            />
          );
        }}
      />
    </SafeAreaView>
  );
}

// ===================== Các thẻ =====================

/**
 * Xin quyền thông báo. Android 13+ phải hỏi người dùng bằng hộp thoại của hệ thống (dùng
 * PermissionsAndroid có sẵn trong React Native). Đã từ chối 2 lần thì Android không hỏi nữa:
 * khi đó mở trang thông báo của LockIn để bật tay.
 */
async function requestNotifications() {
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

function PermissionCard({ perm, onChanged }: { perm: PermissionStatus; onChanged: () => void }) {
  const ok = perm.usageAccess && perm.accessibility && perm.notifications && perm.batteryUnrestricted && perm.exactAlarm;
  return (
    <View style={[styles.card, !ok && styles.warnCard]}>
      <Text style={styles.cardTitle}>Quyền</Text>
      <PermRow
        name="Truy cập dữ liệu sử dụng"
        why="Để biết bạn đã học bao lâu."
        on={perm.usageAccess}
        onOpen={() => LockinCore.openSettings('usage')}
      />
      <PermRow
        name="Gác cổng (Trợ năng)"
        why="Để khóa app bị giới hạn, kể cả khi LockIn đã tắt."
        on={perm.accessibility}
        onOpen={() => LockinCore.openSettings('accessibility')}
      />
      <PermRow
        name="Thông báo"
        why="Để nhắc khi tới giờ mà chưa học đủ."
        on={perm.notifications}
        onOpen={() => requestNotifications().finally(onChanged)}
      />
      <PermRow
        name="Pin không hạn chế"
        why="Để Android không tắt gác cổng và báo thức khi máy ngủ."
        on={perm.batteryUnrestricted}
        onOpen={() => LockinCore.openSettings('battery')}
      />
      <PermRow
        name="Báo thức chính xác"
        why="Để nhắc đúng giờ."
        on={perm.exactAlarm}
        onOpen={() => LockinCore.openSettings('appInfo')}
      />
    </View>
  );
}

function PermRow(props: { name: string; why: string; on: boolean; onOpen: () => void }) {
  return (
    <View style={styles.switchRow} accessible accessibilityLabel={`${props.name}: ${props.on ? 'đang bật' : 'chưa bật'}`}>
      <View style={styles.flex}>
        <Text style={styles.label}>{props.name}</Text>
        <Text style={[styles.hint, { color: props.on ? GREEN : ORANGE }]}>
          {props.on ? 'Đang bật ✓' : `Chưa bật. ${props.why}`}
        </Text>
      </View>
      {!props.on && (
        <Pressable style={styles.smallButton} onPress={props.onOpen} accessibilityLabel={`Mở cài đặt ${props.name}`}>
          <Text style={styles.smallButtonText}>Mở</Text>
        </Pressable>
      )}
    </View>
  );
}

const KINDS: { kind: Kind; text: string }[] = [
  { kind: 'NORMAL', text: 'Thường' },
  { kind: 'MANDATORY', text: 'Bắt buộc' },
  { kind: 'RESTRICTED', text: 'Giới hạn' },
];

function AppRow(props: {
  app: InstalledApp;
  rule: AppRule | undefined;
  onKind: (k: Kind) => void;
  onPatch: (p: Partial<AppRule>) => void;
}) {
  const { app, rule } = props;
  const kind: Kind = rule?.type ?? 'NORMAL';
  const [limitDraft, setLimitDraft] = useState(rule?.dailyLimitMin ? String(rule.dailyLimitMin) : '');
  const n = Number(limitDraft);
  const limitValid = limitDraft.trim() === '' || (Number.isInteger(n) && n >= 1 && n <= 1440);
  const newLimit = limitDraft.trim() === '' ? null : n;
  const limitDirty = limitValid && newLimit !== (rule?.dailyLimitMin ?? null);

  return (
    <View style={styles.appRow}>
      <View style={styles.inlineCenter}>
        <Image source={{ uri: app.iconPath }} style={styles.icon} />
        <View style={styles.flex}>
          <Text style={styles.appLabel} numberOfLines={1}>
            {app.label}
          </Text>
          <Text style={styles.appPkg} numberOfLines={1}>
            {app.packageName}
          </Text>
        </View>
      </View>

      <View style={styles.segment}>
        {KINDS.map(({ kind: k, text }) => (
          <Pressable
            key={k}
            style={[styles.segmentItem, kind === k && styles.segmentOn]}
            onPress={() => kind !== k && props.onKind(k)}
            accessibilityLabel={`${text} ${app.label}`}
            accessibilityState={{ selected: kind === k }}
          >
            <Text style={[styles.segmentText, kind === k && styles.segmentTextOn]}>{text}</Text>
          </Pressable>
        ))}
      </View>

      {rule?.type === 'RESTRICTED' && (
        <View style={styles.restrictBox}>
          <View style={styles.inlineCenter}>
            <Text style={[styles.label, styles.flex]}>Khóa đến khi đủ mục tiêu ngày</Text>
            <Switch
              value={rule.lockUntilKpi}
              onValueChange={(v) => props.onPatch({ lockUntilKpi: v })}
              trackColor={{ true: ORANGE, false: '#333' }}
              thumbColor="#FFFFFF"
              accessibilityLabel={`Khóa đến khi đủ KPI ${app.label}`}
            />
          </View>
          <View style={[styles.inlineCenter, styles.limitRow]}>
            <Text style={[styles.label, styles.flex]}>Hạn mức mỗi ngày (phút)</Text>
            <TextInput
              style={[styles.input, styles.limitInput]}
              keyboardType="number-pad"
              value={limitDraft}
              onChangeText={setLimitDraft}
              placeholder="không"
              placeholderTextColor="#666"
              maxLength={4}
              accessibilityLabel={`Hạn mức ${app.label}`}
            />
            <Pressable
              style={[styles.smallButton, !limitDirty && styles.disabled]}
              disabled={!limitDirty}
              onPress={() => props.onPatch({ dailyLimitMin: newLimit })}
              accessibilityLabel={`Lưu hạn mức ${app.label}`}
            >
              <Text style={styles.smallButtonText}>Lưu</Text>
            </Pressable>
          </View>
          {!limitValid && <Text style={styles.hint}>Nhập số nguyên từ 1 đến 1440, hoặc để trống.</Text>}
        </View>
      )}
    </View>
  );
}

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

const PER_DAY_CHOICES = [0, 1, 2];

/** Mở khẩn cấp (DESIGN 5.7): số lượt mỗi ngày (0–2) và câu cam kết phải gõ lại ở màn thử thách. */
function EmergencyCard({
  settings,
  today,
  onSave,
}: {
  settings: Settings;
  today: Today | null;
  onSave: (patch: Partial<Settings>) => void;
}) {
  const [draft, setDraft] = useState(settings.commitmentText);
  const valid = draft.trim() !== '';
  const dirty = valid && draft.trim() !== settings.commitmentText;

  return (
    <View style={styles.card}>
      <Text style={styles.cardTitle}>Mở khẩn cấp</Text>
      <Text style={styles.hint}>
        Trên màn khóa có nút mở app đang bị chặn trong {settings.emergencyMinutes} phút. Muốn mở phải gõ lại đúng câu
        cam kết.
      </Text>

      <Text style={[styles.label, styles.gapTop]}>Số lượt mỗi ngày</Text>
      <View style={styles.segment}>
        {PER_DAY_CHOICES.map((n) => {
          const on = settings.emergencyPerDay === n;
          return (
            <Pressable
              key={n}
              style={[styles.segmentItem, on && styles.segmentOn]}
              onPress={() => !on && onSave({ emergencyPerDay: n })}
              accessibilityLabel={`${n} lượt mở khẩn cấp mỗi ngày`}
              accessibilityState={{ selected: on }}
            >
              <Text style={[styles.segmentText, on && styles.segmentTextOn]}>{n === 0 ? 'Tắt' : `${n} lượt`}</Text>
            </Pressable>
          );
        })}
      </View>
      {today && (
        <Text style={styles.hint}>
          Hôm nay đã dùng {today.emergencyUsed} lượt, còn {today.emergencyLeft} lượt.
        </Text>
      )}

      <Text style={[styles.label, styles.gapTop]}>Câu cam kết</Text>
      <View style={styles.inlineRow}>
        <TextInput
          style={[styles.input, styles.flex]}
          value={draft}
          onChangeText={setDraft}
          multiline
          autoCorrect={false}
          accessibilityLabel="Câu cam kết"
        />
        <Pressable
          style={[styles.smallButton, !dirty && styles.disabled]}
          disabled={!dirty}
          onPress={() => onSave({ commitmentText: draft.trim() })}
          accessibilityLabel="Lưu câu cam kết"
        >
          <Text style={styles.buttonText}>Lưu</Text>
        </Pressable>
      </View>
      <Text style={styles.hint}>
        {valid
          ? dirty
            ? 'Chưa lưu.'
            : 'Đã lưu ✓'
          : 'Câu cam kết không được để trống.'}
      </Text>
    </View>
  );
}

const TIME_RE = /^(\d{1,2}):(\d{2})$/;

/** "7:05" → "07:05"; giờ sai thì trả về null. */
function normalizeTime(text: string): string | null {
  const m = TIME_RE.exec(text.trim());
  if (!m) return null;
  const h = Number(m[1]);
  const min = Number(m[2]);
  if (h > 23 || min > 59) return null;
  return `${pad(h)}:${pad(min)}`;
}

function ReminderCard(props: {
  times: string[];
  nextAt: number | null;
  onSave: (times: string[]) => void;
  onError: (e: string) => void;
}) {
  const [draft, setDraft] = useState('');
  const [testMsg, setTestMsg] = useState<string | null>(null);
  const time = normalizeTime(draft);
  const canAdd = time !== null && !props.times.includes(time);

  const sendTest = () => {
    LockinCore.sendTestNotification()
      .then((ok) => setTestMsg(ok ? 'Đã gửi thông báo thử.' : 'Thông báo của LockIn đang bị tắt.'))
      .catch((e) => props.onError(String(e)));
  };

  return (
    <View style={styles.card}>
      <Text style={styles.cardTitle}>Nhắc nhở học</Text>
      <Text style={styles.hint}>Tới giờ mà chưa học đủ thì LockIn gửi thông báo. Đã đủ thì không nhắc.</Text>

      <View style={styles.chips}>
        {props.times.length === 0 && <Text style={styles.muted}>Chưa có giờ nhắc nào.</Text>}
        {props.times.map((t) => (
          <Pressable
            key={t}
            style={styles.chip}
            onPress={() => props.onSave(props.times.filter((x) => x !== t))}
            accessibilityLabel={`Xóa giờ nhắc ${t}`}
          >
            <Text style={styles.chipText}>{t}  ✕</Text>
          </Pressable>
        ))}
      </View>

      <View style={styles.inlineRow}>
        <TextInput
          style={[styles.input, styles.flex]}
          value={draft}
          onChangeText={setDraft}
          placeholder="Giờ mới, ví dụ 20:00"
          placeholderTextColor="#666"
          keyboardType="numbers-and-punctuation"
          maxLength={5}
          accessibilityLabel="Giờ nhắc mới"
        />
        <Pressable
          style={[styles.smallButton, !canAdd && styles.disabled]}
          disabled={!canAdd}
          onPress={() => {
            if (!time) return;
            props.onSave([...props.times, time]);
            setDraft('');
          }}
          accessibilityLabel="Thêm giờ nhắc"
        >
          <Text style={styles.buttonText}>Thêm</Text>
        </Pressable>
      </View>
      {draft.trim() !== '' && time === null && <Text style={styles.hint}>Nhập giờ dạng HH:MM, ví dụ 21:30.</Text>}

      <Text style={[styles.label, styles.gapTop]}>
        Lần nhắc kế tiếp: {props.nextAt ? formatDateTime(props.nextAt) : 'không có'}
      </Text>

      <View style={styles.inlineRow}>
        <Pressable style={[styles.button, styles.flex, styles.noTop]} onPress={sendTest} accessibilityLabel="Gửi thông báo thử">
          <Text style={styles.buttonText}>Gửi thông báo thử</Text>
        </Pressable>
        <Pressable
          style={[styles.buttonDark, styles.flex]}
          onPress={() => LockinCore.openSettings('channel')}
          accessibilityLabel="Chỉnh chuông rung"
        >
          <Text style={styles.buttonDarkText}>Chuông / rung</Text>
        </Pressable>
      </View>
      {testMsg && <Text style={styles.hint}>{testMsg}</Text>}

      <Link href="/gatekeeper-log" asChild>
        <Pressable style={styles.linkRow} accessibilityLabel="Mở nhật ký gác cổng">
          <Text style={styles.label}>Nhật ký gác cổng</Text>
          <Text style={styles.muted}>›</Text>
        </Pressable>
      </Link>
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

/** Mili giây → "20:00 hôm nay" / "20:00 ngày mai" / "20:00 18/12". */
function formatDateTime(ms: number): string {
  const d = new Date(ms);
  const hm = `${pad(d.getHours())}:${pad(d.getMinutes())}`;
  const now = new Date();
  const dayDiff = Math.round(
    (new Date(d.getFullYear(), d.getMonth(), d.getDate()).getTime() -
      new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime()) /
      86_400_000,
  );
  if (dayDiff === 0) return `${hm} hôm nay`;
  if (dayDiff === 1) return `${hm} ngày mai`;
  return `${hm} ${pad(d.getDate())}/${pad(d.getMonth() + 1)}`;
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
  gapTop: { marginTop: 14 },
  noTop: { marginTop: 0 },
  buttonDark: {
    backgroundColor: '#222222',
    borderRadius: 12,
    paddingVertical: 12,
    alignItems: 'center',
    marginLeft: 10,
  },
  buttonDarkText: { color: '#FFFFFF', fontSize: 16, fontWeight: '700' },
  chips: { flexDirection: 'row', flexWrap: 'wrap', marginTop: 10 },
  chip: {
    backgroundColor: '#222222',
    borderRadius: 16,
    paddingHorizontal: 14,
    paddingVertical: 8,
    marginRight: 8,
    marginBottom: 8,
  },
  chipText: { color: '#FFFFFF', fontSize: 15, fontWeight: '600' },
  linkRow: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    marginTop: 16,
    paddingTop: 12,
    borderTopWidth: StyleSheet.hairlineWidth,
    borderTopColor: '#333333',
  },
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
    paddingVertical: 10,
    borderBottomWidth: StyleSheet.hairlineWidth,
    borderBottomColor: '#222222',
  },
  inlineCenter: { flexDirection: 'row', alignItems: 'center' },
  segment: {
    flexDirection: 'row',
    backgroundColor: '#1C1C1C',
    borderRadius: 10,
    marginTop: 8,
    padding: 3,
  },
  segmentItem: { flex: 1, paddingVertical: 7, borderRadius: 8, alignItems: 'center' },
  segmentOn: { backgroundColor: ORANGE },
  segmentText: { color: '#9E9E9E', fontSize: 13, fontWeight: '600' },
  segmentTextOn: { color: '#000000' },
  restrictBox: { backgroundColor: '#111111', borderRadius: 10, padding: 10, marginTop: 8 },
  limitRow: { marginTop: 8 },
  limitInput: { width: 80, textAlign: 'center', paddingVertical: 6 },
  smallButtonText: { color: '#000000', fontSize: 14, fontWeight: '700', paddingVertical: 8 },
  icon: { width: 40, height: 40, borderRadius: 10, marginRight: 12 },
  appLabel: { color: '#FFFFFF', fontSize: 15 },
  appPkg: { color: '#666666', fontSize: 11 },
  footer: { textAlign: 'center', marginTop: 24 },
});
