// Kho dữ liệu dùng chung cho 4 tab: dòng hôm nay, Sổ ngày, cài đặt, quy tắc app, quyền, trạng thái gác cổng.
// Kotlin vẫn là "thủ thư" duy nhất (DESIGN 3.1): kho này chỉ giữ BẢN SAO để hiển thị, đọc lại mỗi 5 giây
// khi LockIn đang mở (và ngay khi quay lại LockIn), không lưu gì xuống máy.

import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { AppState, StyleSheet, Text, View } from 'react-native';

import { errorText } from './format';
import { guardOf, lockedText, type Guard } from './guard';
import {
  LockinCore,
  type AppRule,
  type DayLog,
  type GatekeeperStatus,
  type PermissionStatus,
  type Settings,
  type Today,
} from './native';
import { accentOf, COLORS, dayStatus, minutesNow, type DayStatus } from './theme';

const REFRESH_MS = 5000;
/** Lấy cả Sổ (dữ liệu chỉ ~10–20 KB mỗi năm, DESIGN 5.9). */
const HISTORY_FROM = '2000-01-01';
const TOAST_MS = 2200;
/** Câu báo lỗi thường dài hơn (ví dụ lý do không được nới luật) nên hiện lâu hơn. */
const TOAST_ERROR_MS = 4500;

type ToastKind = 'ok' | 'error';

type LockinStore = {
  today: Today | null;
  /** Toàn bộ Sổ ngày, cũ trước mới sau. Dòng hôm nay luôn là số mới nhất. */
  days: DayLog[];
  settings: Settings | null;
  rules: AppRule[];
  perm: PermissionStatus | null;
  gate: GatekeeperStatus | null;
  readError: string | null;
  /** Trạng thái trong ngày và màu chủ đạo tương ứng (DESIGN 8). */
  status: DayStatus;
  accent: string;
  /** App học chính: app đã chọn (nếu vẫn là app bắt buộc), nếu không thì app bắt buộc đầu tiên. */
  studyApp: AppRule | null;
  /** Chặn nới luật khi chưa đủ mục tiêu (DESIGN 5.12): giao diện làm mờ các lựa chọn nới luật. */
  guard: Guard;
  /** Báo "Học đủ X phút nữa mới đổi được" khi chạm vào lựa chọn bị làm mờ. */
  warnLocked: () => void;
  lastSync: number | null;
  refresh: () => Promise<void>;
  /** Đọc lại TẤT CẢ (sau khi nhập bản sao lưu). */
  reloadAll: () => Promise<void>;
  /** Lưu một phần cài đặt. Thành công thì hiện [savedText] (mặc định "Đã lưu ✓"). */
  saveSettings: (patch: Partial<Settings>, savedText?: string) => Promise<boolean>;
  /** Lưu TOÀN BỘ danh sách quy tắc. Thành công thì hiện [savedText]. */
  saveRules: (next: AppRule[], savedText?: string) => Promise<boolean>;
  showToast: (text: string, kind?: ToastKind) => void;
};

const Ctx = createContext<LockinStore | null>(null);

export function useLockin(): LockinStore {
  const v = useContext(Ctx);
  if (!v) throw new Error('useLockin phải nằm trong <LockinProvider>');
  return v;
}

export function LockinProvider({ children }: { children: ReactNode }) {
  const [today, setToday] = useState<Today | null>(null);
  const [history, setHistory] = useState<DayLog[]>([]);
  const [settings, setSettings] = useState<Settings | null>(null);
  const [rules, setRules] = useState<AppRule[]>([]);
  const [perm, setPerm] = useState<PermissionStatus | null>(null);
  const [gate, setGate] = useState<GatekeeperStatus | null>(null);
  const [readError, setReadError] = useState<string | null>(null);
  const [lastSync, setLastSync] = useState<number | null>(null);
  const [active, setActive] = useState(AppState.currentState === 'active');
  const [toast, setToast] = useState<{ id: number; text: string; kind: ToastKind } | null>(null);
  // Ngày của lần đọc Sổ ngày gần nhất: sang ngày mới (vừa chốt sổ) thì đọc lại cả Sổ.
  const historyDate = useRef<string | null>(null);

  useEffect(() => {
    const sub = AppState.addEventListener('change', (s) => setActive(s === 'active'));
    return () => sub.remove();
  }, []);

  const showToast = useCallback((text: string, kind: ToastKind = 'ok') => {
    setToast({ id: Date.now(), text, kind });
  }, []);

  useEffect(() => {
    if (!toast) return;
    const ms = toast.kind === 'error' ? TOAST_ERROR_MS : TOAST_MS;
    const t = setTimeout(() => setToast((cur) => (cur?.id === toast.id ? null : cur)), ms);
    return () => clearTimeout(t);
  }, [toast]);

  const refresh = useCallback(async (forceHistory = false) => {
    try {
      // Mọi hàm Kotlin đều tự chốt sổ trước khi trả kết quả.
      const [t, g, p] = await Promise.all([
        LockinCore.getToday(),
        LockinCore.getGatekeeperStatus(),
        LockinCore.getPermissionStatus(),
      ]);
      if (forceHistory || historyDate.current !== t.date) {
        setHistory(await LockinCore.getHistory(HISTORY_FROM, t.date));
        historyDate.current = t.date;
      }
      setToday(t);
      setGate(g);
      setPerm(p);
      setLastSync(Date.now());
      setReadError(null);
    } catch (e) {
      setReadError(errorText(e));
    }
  }, []);

  const loadConfig = useCallback(async () => {
    try {
      const [s, r] = await Promise.all([LockinCore.getSettings(), LockinCore.getRules()]);
      setSettings(s);
      setRules(r);
    } catch (e) {
      setReadError(errorText(e));
    }
  }, []);

  const reloadAll = useCallback(async () => {
    await loadConfig();
    await refresh(true);
  }, [loadConfig, refresh]);

  // Cài đặt và quy tắc chỉ cần đọc một lần lúc mở LockIn (sau đó chỉ đổi khi chính LockIn lưu).
  useEffect(() => {
    const t = setTimeout(() => loadConfig(), 0);
    return () => clearTimeout(t);
  }, [loadConfig]);

  // Đang mở LockIn thì đọc ngay, rồi đọc lại mỗi 5 giây. Ra khỏi LockIn thì dừng (không chạy nền).
  useEffect(() => {
    if (!active) return;
    const first = setTimeout(() => refresh(), 0);
    const id = setInterval(() => refresh(), REFRESH_MS);
    return () => {
      clearTimeout(first);
      clearInterval(id);
    };
  }, [active, refresh]);

  const saveSettings = useCallback(
    async (patch: Partial<Settings>, savedText = 'Đã lưu ✓') => {
      try {
        await LockinCore.saveSettings(patch);
        setSettings(await LockinCore.getSettings());
        showToast(savedText);
        // Đổi mục tiêu gốc thì mục tiêu hôm nay đổi theo: đọc lại ngay.
        await refresh(true);
        return true;
      } catch (e) {
        showToast(errorText(e), 'error');
        return false;
      }
    },
    [refresh, showToast],
  );

  const saveRules = useCallback(
    async (next: AppRule[], savedText = 'Đã lưu ✓') => {
      setRules(next); // hiện ngay, không chờ Kotlin
      try {
        await LockinCore.saveRules(next);
        showToast(savedText);
        await refresh(true);
        return true;
      } catch (e) {
        showToast(errorText(e), 'error');
        setRules(await LockinCore.getRules()); // lưu lỗi: hiện lại đúng dữ liệu trong Sổ
        return false;
      }
    },
    [refresh, showToast],
  );

  // Sổ ngày với dòng hôm nay là số mới nhất (Sổ đọc ít lần hơn dòng hôm nay).
  const days = useMemo(() => {
    if (!today) return history;
    const live: DayLog = {
      date: today.date,
      baseMin: today.baseMin,
      targetMin: today.targetMin,
      studiedSec: today.studiedSec,
      emergencyUsed: today.emergencyUsed,
      closed: false,
    };
    return [...history.filter((d) => d.date !== today.date), live].sort((a, b) => (a.date < b.date ? -1 : 1));
  }, [history, today]);

  // Tính theo giờ của lần đọc gần nhất (mỗi 5 giây), nên màu tự đổi khi qua mốc nhắc cuối.
  const status: DayStatus =
    today && lastSync ? dayStatus(today.met, settings?.reminderTimes ?? [], minutesNow(new Date(lastSync))) : 'behind';

  const studyApp = useMemo(() => {
    const mandatory = rules.filter((r) => r.type === 'MANDATORY');
    return mandatory.find((r) => r.packageName === settings?.primaryStudyApp) ?? mandatory[0] ?? null;
  }, [rules, settings?.primaryStudyApp]);

  // Tính theo giờ của lần đọc gần nhất (mỗi 5 giây), nên hết 10 phút hoàn tác thì tự làm mờ lại.
  const guard = useMemo(() => guardOf(today, lastSync ?? 0), [today, lastSync]);
  const warnLocked = useCallback(() => showToast(lockedText(guard.missingMin), 'error'), [guard.missingMin, showToast]);

  const value: LockinStore = {
    today,
    days,
    settings,
    rules,
    perm,
    gate,
    readError,
    status,
    accent: accentOf(status),
    studyApp,
    guard,
    warnLocked,
    lastSync,
    refresh,
    reloadAll,
    saveSettings,
    saveRules,
    showToast,
  };

  return (
    <Ctx.Provider value={value}>
      <View style={styles.flex}>
        {children}
        {toast && (
          <View pointerEvents="none" style={styles.toastWrap}>
            <View
              style={[styles.toast, { borderColor: toast.kind === 'ok' ? COLORS.green : COLORS.red }]}
              accessibilityLiveRegion="polite"
            >
              <Text style={[styles.toastText, { color: toast.kind === 'ok' ? COLORS.green : COLORS.red }]}>
                {toast.text}
              </Text>
            </View>
          </View>
        )}
      </View>
    </Ctx.Provider>
  );
}

const styles = StyleSheet.create({
  flex: { flex: 1, backgroundColor: COLORS.bg },
  toastWrap: { position: 'absolute', left: 16, right: 16, bottom: 110, alignItems: 'center' },
  toast: {
    backgroundColor: '#0D0D0D',
    borderWidth: 1,
    borderRadius: 14,
    paddingHorizontal: 18,
    paddingVertical: 12,
    maxWidth: '100%',
  },
  toastText: { fontSize: 15, fontWeight: '700', textAlign: 'center' },
});
