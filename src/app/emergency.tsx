import { router, useLocalSearchParams } from 'expo-router';
import { useEffect, useState } from 'react';
import { Pressable, ScrollView, StyleSheet, Text, TextInput, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { LockinCore, type AppRule, type Settings, type Today } from '../lib/native';

// MÀN THỬ THÁCH "MỞ KHẨN CẤP" (DESIGN 5.7, quyết định #25, #26).
// Mở từ nút "Mở khẩn cấp" trên màn khóa, qua đường dẫn lockin://emergency?pkg=<app đang bị chặn>.
// Thử thách v1: gõ lại CHÍNH XÁC câu cam kết (kể cả dấu, hoa/thường, dấu câu); bỏ qua khoảng trắng
// ở đầu và cuối. Vượt qua thì Kotlin cấp phiên (mặc định 5 phút) rồi mở đúng app đó.
// Hết giờ mà vẫn ở trong app thì gác cổng khóa lại.

const ORANGE = '#FF8A00';
const GREEN = '#2ECC71';
const RED = '#FF5252';

/**
 * Chuẩn hóa để so sánh: bỏ khoảng trắng đầu/cuối, và đưa chữ có dấu về cùng một cách mã hóa (NFC).
 * Lý do NFC: cùng chữ "ọ" nhưng bàn phím này gửi 1 ký tự, bàn phím khác gửi 2 ký tự (chữ + dấu).
 * Nhìn giống hệt nhau thì phải được tính là khớp; đây không phải nới lỏng thử thách.
 */
function normalize(s: string): string {
  const t = s.trim();
  return typeof t.normalize === 'function' ? t.normalize('NFC') : t;
}

export default function EmergencyScreen() {
  const { pkg } = useLocalSearchParams<{ pkg?: string }>();
  const [settings, setSettings] = useState<Settings | null>(null);
  const [today, setToday] = useState<Today | null>(null);
  // undefined = đang đọc; null = app này không có quy tắc nào.
  const [rule, setRule] = useState<AppRule | null | undefined>(undefined);
  const [typed, setTyped] = useState('');
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<string | null>(null);

  useEffect(() => {
    if (!pkg) return;
    Promise.all([LockinCore.getSettings(), LockinCore.getToday(), LockinCore.getRules()])
      .then(([s, t, rules]) => {
        setSettings(s);
        setToday(t);
        setRule(rules.find((r) => r.packageName === pkg) ?? null);
      })
      .catch((e) => setMessage(String(e)));
  }, [pkg]);

  // Rời màn này: quay lại màn trước nếu có, nếu không (LockIn vừa được mở thẳng vào đây) thì về màn chính.
  const leave = () => (router.canGoBack() ? router.back() : router.replace('/'));

  const label = rule?.label ?? pkg ?? 'App';
  const minutes = settings?.emergencyMinutes ?? 5;
  const matched = settings != null && normalize(typed) === normalize(settings.commitmentText);

  const confirm = () => {
    if (!pkg || busy) return;
    setBusy(true);
    setMessage(null);
    LockinCore.grantEmergencyUnlock(pkg)
      .then((r) => {
        if (r.ok) {
          // Kotlin đã mở app; dọn màn này để lần sau mở LockIn là thấy màn chính.
          router.replace('/');
          return;
        }
        setMessage(
          r.reason === 'NO_QUOTA'
            ? 'Hôm nay đã hết lượt mở khẩn cấp.'
            : `${label} không thuộc nhóm bị giới hạn, không cần mở khẩn cấp.`,
        );
        LockinCore.getToday().then(setToday);
      })
      .catch((e) => setMessage(String(e)))
      .finally(() => setBusy(false));
  };

  // ----- Các trường hợp không làm thử thách được -----

  let blocker: string | null = null;
  if (!pkg) blocker = 'Thiếu tên app cần mở.';
  else if (rule === null || (rule && rule.type !== 'RESTRICTED')) {
    blocker = `${label} không thuộc nhóm bị giới hạn, không cần mở khẩn cấp.`;
  } else if (today && settings && today.emergencyLeft <= 0) {
    blocker =
      settings.emergencyPerDay === 0
        ? 'Mở khẩn cấp đang tắt (0 lượt mỗi ngày).'
        : `Hôm nay đã dùng hết ${settings.emergencyPerDay} lượt mở khẩn cấp.`;
  }

  return (
    <SafeAreaView style={styles.screen}>
      <ScrollView contentContainerStyle={styles.content} keyboardShouldPersistTaps="handled">
        <Text style={styles.title}>Mở khẩn cấp</Text>

        {blocker ? (
          <View style={styles.card}>
            <Text style={styles.label}>{blocker}</Text>
            <Pressable style={styles.button} onPress={leave} accessibilityLabel="Quay lại">
              <Text style={styles.buttonText}>Quay lại</Text>
            </Pressable>
          </View>
        ) : !settings || !today || rule === undefined ? (
          <Text style={styles.muted}>{message ?? 'Đang đọc…'}</Text>
        ) : (
          <>
            <Text style={styles.subtitle}>
              Mở {label} trong {minutes} phút · còn {today.emergencyLeft}/{settings.emergencyPerDay} lượt hôm nay
            </Text>

            <View style={styles.card}>
              <Text style={styles.label}>Gõ lại chính xác câu cam kết của bạn:</Text>
              {/* selectable mặc định là false: không chép được câu này để dán vào ô bên dưới. */}
              <Text style={styles.quote}>{settings.commitmentText}</Text>

              <TextInput
                style={styles.input}
                value={typed}
                onChangeText={setTyped}
                placeholder="Gõ câu cam kết ở đây"
                placeholderTextColor="#666"
                multiline
                autoCorrect={false}
                autoCapitalize="none"
                spellCheck={false}
                autoComplete="off"
                importantForAutofill="no"
                // Ẩn menu Dán: phải tự gõ, không dán được.
                contextMenuHidden
                accessibilityLabel="Câu cam kết"
              />
              <Text style={[styles.hint, { color: matched ? GREEN : '#777777' }]}>
                {matched ? 'Khớp ✓' : 'Phải giống hệt từng chữ, từng dấu (không tính khoảng trắng ở đầu và cuối).'}
              </Text>

              <Pressable
                style={[styles.button, (!matched || busy) && styles.disabled]}
                disabled={!matched || busy}
                onPress={confirm}
                accessibilityLabel={`Mở ${label} trong ${minutes} phút`}
              >
                <Text style={styles.buttonText}>
                  {busy ? 'Đang mở…' : `Mở ${label} trong ${minutes} phút`}
                </Text>
              </Pressable>
              <Text style={styles.hint}>
                Hết {minutes} phút mà vẫn đang ở trong {label} thì app sẽ bị khóa lại.
              </Text>
            </View>

            {message && <Text style={styles.error}>{message}</Text>}

            <Pressable style={styles.buttonDark} onPress={leave} accessibilityLabel="Thôi, quay lại học">
              <Text style={styles.buttonDarkText}>Thôi, quay lại học</Text>
            </Pressable>
          </>
        )}
      </ScrollView>
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  screen: { flex: 1, backgroundColor: '#000000' },
  content: { padding: 20, paddingBottom: 40 },
  title: { color: ORANGE, fontSize: 32, fontWeight: '800', marginTop: 8 },
  subtitle: { color: '#CCCCCC', fontSize: 15, marginTop: 6, marginBottom: 16 },
  card: { backgroundColor: '#111111', borderRadius: 16, padding: 16, marginTop: 8, marginBottom: 16 },
  label: { color: '#FFFFFF', fontSize: 15 },
  muted: { color: '#9E9E9E', fontSize: 14, marginTop: 12 },
  hint: { color: '#777777', fontSize: 12, marginTop: 6 },
  quote: {
    color: ORANGE,
    fontSize: 18,
    fontWeight: '700',
    marginVertical: 12,
    paddingLeft: 12,
    borderLeftWidth: 3,
    borderLeftColor: ORANGE,
  },
  input: {
    backgroundColor: '#1C1C1C',
    color: '#FFFFFF',
    borderRadius: 12,
    paddingHorizontal: 14,
    paddingVertical: 10,
    fontSize: 16,
    minHeight: 64,
    textAlignVertical: 'top',
  },
  error: { color: RED, fontSize: 14, marginBottom: 12 },
  button: { backgroundColor: ORANGE, borderRadius: 12, paddingVertical: 14, alignItems: 'center', marginTop: 14 },
  buttonText: { color: '#000000', fontSize: 16, fontWeight: '700' },
  disabled: { opacity: 0.35 },
  buttonDark: { backgroundColor: '#222222', borderRadius: 12, paddingVertical: 14, alignItems: 'center' },
  buttonDarkText: { color: '#FFFFFF', fontSize: 16, fontWeight: '700' },
});
