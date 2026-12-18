import { router } from 'expo-router';
import { useMemo, useState } from 'react';
import { Image, Pressable, StyleSheet, Switch, Text, TextInput, View } from 'react-native';

import { GuardNote } from '../../components/GuardNote';
import { Button, Hint, Screen, Section, Segment, ui } from '../../components/ui';
import { errorText, formatDateTime, normalizeTime } from '../../lib/format';
import { LockinCore } from '../../lib/native';
import { allGranted, openPermission, PERMISSIONS } from '../../lib/permissions';
import { useLockin } from '../../lib/store';
import { COLORS } from '../../lib/theme';
import { useBackup } from '../../lib/useBackup';

// TAB 4 – CÀI ĐẶT (DESIGN 8): quyền, giờ nhắc, trả nợ, giờ bắt đầu khóa, app học chính, mở khẩn cấp, sao lưu,
// nhật ký gác cổng. Bản 6 (DESIGN 5.12): chưa đủ mục tiêu thì các lựa chọn NỚI LUẬT bị làm mờ.
// Bản 7 (DESIGN 8, quyết định #32): mỗi thẻ là một MỤC THU GỌN (Section), đóng thì chỉ hiện một dòng tóm tắt.
type SectionKey = 'perm' | 'reminder' | 'goal' | 'study' | 'emergency' | 'backup';

export default function SettingsScreen() {
  const { settings, accent, guard, perm, rules, studyApp, today, gate } = useLockin();
  const build = useMemo(() => LockinCore.getBuildInfo(), []);
  // Mục đang mở (mỗi lúc chỉ một mục). Chưa chọn thì mở mục Quyền nếu còn thiếu quyền, còn lại đóng hết.
  const [picked, setPicked] = useState<SectionKey | null | undefined>(undefined);
  const missingPerms = perm ? PERMISSIONS.filter((p) => !perm[p.key]).length : 0;
  const open = picked === undefined ? (missingPerms > 0 ? 'perm' : null) : picked;
  const toggle = (k: SectionKey) => setPicked(open === k ? null : k);
  const sec = (k: SectionKey) => ({ open: open === k, onToggle: () => toggle(k) });

  const hasStudyApp = rules.some((r) => r.type === 'MANDATORY');

  return (
    <Screen tabs title="Cài đặt">
      <GuardNote guard={guard} />
      {perm && (
        <Section
          title="Quyền"
          summary={missingPerms === 0 ? `Đủ ${PERMISSIONS.length}/${PERMISSIONS.length} quyền ✓` : `Còn thiếu ${missingPerms} quyền: chạm để xem`}
          summaryColor={missingPerms === 0 ? COLORS.green : COLORS.red}
          accent={missingPerms === 0 ? undefined : COLORS.red}
          {...sec('perm')}
        >
          <PermissionCard />
        </Section>
      )}
      {settings ? (
        <>
          <Section
            title="Nhắc nhở học"
            summary={settings.reminderTimes.length ? [...settings.reminderTimes].sort().join(' · ') : 'Chưa có giờ nhắc nào'}
            {...sec('reminder')}
          >
            <ReminderCard />
          </Section>
          <Section
            title="Mục tiêu và nợ"
            summary={`${settings.baseTargetMin} phút/ngày · trả nợ ${settings.debtMode ? 'bật' : 'tắt'} · khóa từ ${settings.lockStartTime}`}
            {...sec('goal')}
          >
            <GoalCard />
          </Section>
          <Section
            title="App học chính"
            summary={hasStudyApp ? (studyApp?.label ?? 'Tự động') : 'Chưa có app học'}
            summaryColor={hasStudyApp ? undefined : COLORS.orange}
            {...sec('study')}
          >
            <StudyAppCard />
          </Section>
          <Section
            title="Mở khẩn cấp"
            summary={
              settings.emergencyPerDay === 0
                ? 'Đang tắt'
                : `${settings.emergencyPerDay} lượt/ngày${today ? ` · hôm nay còn ${today.emergencyLeft}` : ''}`
            }
            {...sec('emergency')}
          >
            <EmergencyCard key={settings.commitmentText} />
          </Section>
        </>
      ) : (
        <Text style={ui.muted}>Đang đọc cài đặt…</Text>
      )}
      <Section title="Sao lưu dữ liệu" summary="Lưu vào Download, chia sẻ, nhập lại" {...sec('backup')}>
        <BackupCard />
      </Section>
      <NavRow
        title="Nhật ký gác cổng"
        summary={gate ? (gate.enabled ? 'Gác cổng đang bật ✓' : 'Gác cổng ĐANG TẮT') : undefined}
        summaryColor={gate ? (gate.enabled ? COLORS.green : COLORS.red) : undefined}
        onPress={() => router.push('/gatekeeper-log')}
      />
      <NavRow title="Hướng dẫn cấp quyền từng bước" onPress={() => router.push('/onboarding')} />
      <View style={styles.footerBox}>
        <Image source={require('../../../assets/logo.png')} style={styles.logo} accessibilityIgnoresInvertColors />
        <Text style={[styles.footer, { color: accent }]}>LockIn</Text>
        <Text style={styles.footerSmall}>
          Bản {build.versionName} ({build.versionCode})
        </Text>
      </View>
    </Screen>
  );
}

/** Một dòng mở sang màn khác (ví dụ Nhật ký gác cổng): cùng kiểu với các mục thu gọn, có dấu ›. */
function NavRow(props: { title: string; summary?: string; summaryColor?: string; onPress: () => void }) {
  return (
    <Pressable
      style={({ pressed }) => [styles.navRow, pressed && styles.pressed]}
      onPress={props.onPress}
      accessibilityRole="button"
      accessibilityLabel={props.title}
    >
      <View style={ui.flex}>
        <Text style={styles.navTitle}>{props.title}</Text>
        {props.summary && <Text style={[styles.navSummary, props.summaryColor ? { color: props.summaryColor } : null]}>{props.summary}</Text>}
      </View>
      <Text style={styles.navArrow}>›</Text>
    </Pressable>
  );
}

// ===================== Quyền (DESIGN 9) =====================

function PermissionCard() {
  const { perm } = useLockin();
  if (!perm) return null;
  return (
    <>
      {PERMISSIONS.map((p) => {
        const on = perm[p.key];
        return (
          <View key={p.key} style={styles.permRow} accessible={false}>
            <View style={ui.flex}>
              <Text style={ui.label}>{p.name}</Text>
              <Hint color={on ? COLORS.green : p.critical ? COLORS.red : COLORS.orange}>
                {on ? 'Đang bật ✓' : `Chưa bật. ${p.why}`}
              </Hint>
            </View>
            {!on && (
              <Button text="Mở cài đặt" kind="dark" small onPress={() => openPermission(p.key)} accessibilityLabel={`Mở cài đặt ${p.name}`} />
            )}
          </View>
        );
      })}
      {allGranted(perm) ? null : <Hint>Không biết bật ở đâu? Xem “Hướng dẫn cấp quyền từng bước” ở cuối trang.</Hint>}
    </>
  );
}

// ===================== Nhắc nhở học (DESIGN 5.8) =====================

function ReminderCard() {
  const { settings, gate, saveSettings, accent, showToast } = useLockin();
  const [draft, setDraft] = useState('');
  const times = settings?.reminderTimes ?? [];
  const time = normalizeTime(draft);
  const canAdd = time !== null && !times.includes(time);

  const sendTest = () =>
    LockinCore.sendTestNotification()
      .then((ok) => showToast(ok ? 'Đã gửi thông báo thử ✓' : 'Thông báo của LockIn đang bị tắt', ok ? 'ok' : 'error'))
      .catch((e) => showToast(errorText(e), 'error'));

  return (
    <>
      <Hint>Tới giờ mà chưa học đủ thì LockIn gửi thông báo. Đã đủ thì không nhắc. Chạm vào giờ để xóa.</Hint>
      <View style={styles.chips}>
        {times.length === 0 && <Text style={ui.muted}>Chưa có giờ nhắc nào.</Text>}
        {times.map((t) => (
          <Pressable
            key={t}
            style={styles.chip}
            onPress={() => saveSettings({ reminderTimes: times.filter((x) => x !== t) }, `Đã xóa giờ nhắc ${t} ✓`)}
            accessibilityRole="button"
            accessibilityLabel={`Xóa giờ nhắc ${t}`}
          >
            <Text style={styles.chipText}>{t} ✕</Text>
          </Pressable>
        ))}
      </View>
      <View style={ui.row}>
        <TextInput
          style={[ui.input, ui.flex]}
          value={draft}
          onChangeText={setDraft}
          placeholder="Giờ mới, ví dụ 20:00"
          placeholderTextColor={COLORS.dim}
          keyboardType="numbers-and-punctuation"
          maxLength={5}
          accessibilityLabel="Giờ nhắc mới"
        />
        <Button
          text="Thêm"
          small
          color={accent}
          disabled={!canAdd}
          onPress={async () => {
            if (time && (await saveSettings({ reminderTimes: [...times, time] }, `Đã thêm giờ nhắc ${time} ✓`))) setDraft('');
          }}
        />
      </View>
      {draft.trim() !== '' && time === null && <Hint color={COLORS.red}>Nhập giờ dạng HH:MM, ví dụ 21:30.</Hint>}
      <Text style={[ui.label, ui.gapTop]}>
        Lần nhắc kế tiếp: {gate?.nextReminderAt ? formatDateTime(gate.nextReminderAt) : 'không có'}
      </Text>
      <View style={[ui.row, ui.gapTop]}>
        <Button text="Gửi thông báo thử" kind="dark" small onPress={sendTest} style={ui.flex} />
        <Button text="Chuông / rung" kind="dark" small onPress={() => LockinCore.openSettings('channel')} style={ui.flex} />
      </View>
    </>
  );
}

// ===================== Mục tiêu và nợ (DESIGN 5.3) =====================

function GoalCard() {
  const { settings, saveSettings, accent, guard, warnLocked } = useLockin();
  if (!settings) return null;
  // Tắt trả nợ là nới luật; bật lên thì lúc nào cũng được.
  const debtBlocked = guard.locked && settings.debtMode;
  return (
    <>
      <View style={styles.switchRow}>
        <View style={ui.flex}>
          <Text style={ui.label}>Chế độ trả nợ</Text>
          <Hint>Học thiếu hôm nay thì cộng vào mục tiêu ngày mai (cộng dồn). Bật/tắt có hiệu lực từ ngày mai.</Hint>
        </View>
        <Switch
          value={settings.debtMode}
          // Bị chặn thì không lưu: công tắc tự bật lại vì giá trị vẫn lấy từ Sổ.
          onValueChange={(v) => {
            if (!v && debtBlocked) warnLocked();
            else saveSettings({ debtMode: v }, `Đã lưu ✓ Trả nợ: ${v ? 'BẬT' : 'TẮT'} (từ ngày mai)`);
          }}
          style={debtBlocked ? styles.dim : undefined}
          trackColor={{ true: accent, false: '#333' }}
          thumbColor="#FFFFFF"
          accessibilityLabel="Chế độ trả nợ"
        />
      </View>
      <Hint>
        Mục tiêu gốc hiện tại: {settings.baseTargetMin} phút/ngày (đổi ở tab Quy tắc).
      </Hint>
      <LockStartRow key={settings.lockStartTime} />
    </>
  );
}

/**
 * Giờ bắt đầu khóa (DESIGN 5.11). Từ 00:00 đến trước giờ này app bị giới hạn mở tự do. Dời muộn hơn là thêm giờ
 * tự do, tức nới luật (DESIGN 5.12); dời sớm hơn thì lúc nào cũng được.
 */
function LockStartRow() {
  const { settings, saveSettings, accent, guard, warnLocked } = useLockin();
  const saved = settings?.lockStartTime ?? '09:00';
  // Lưu xong, dòng này được dựng lại (key ở trên) nên ô nhập hiện đúng giờ đã lưu.
  const [draft, setDraft] = useState(saved);
  const time = normalizeTime(draft);
  const dirty = time !== null && time !== saved;
  // "HH:MM" so sánh chuỗi cũng là so sánh giờ.
  const blocked = dirty && guard.locked && time > saved;

  return (
    <View style={styles.lockStart}>
      <Text style={ui.label}>Giờ bắt đầu khóa</Text>
      <View style={[ui.row, styles.gap8]}>
        <TextInput
          style={[ui.input, ui.flex]}
          value={draft}
          onChangeText={setDraft}
          placeholder="09:00"
          placeholderTextColor={COLORS.dim}
          keyboardType="numbers-and-punctuation"
          maxLength={5}
          accessibilityLabel="Giờ bắt đầu khóa"
        />
        <Button
          text="Lưu"
          small
          color={accent}
          disabled={!dirty}
          dimmed={blocked}
          onPress={() =>
            blocked ? warnLocked() : time && saveSettings({ lockStartTime: time }, `Đã lưu ✓ Giờ bắt đầu khóa ${time}`)
          }
          accessibilityLabel="Lưu giờ bắt đầu khóa"
        />
      </View>
      <Hint color={draft.trim() !== '' && time === null ? COLORS.red : dirty ? COLORS.orange : undefined}>
        {draft.trim() !== '' && time === null
          ? 'Nhập giờ dạng HH:MM, ví dụ 09:00.'
          : blocked
            ? `Dời muộn hơn là thêm giờ tự do: học đủ ${guard.missingMin} phút nữa mới dời được.`
            : dirty
              ? 'Chưa lưu.'
              : saved === '00:00'
                ? 'Không có giờ tự do: app bị giới hạn bị khóa cả ngày.'
                : `Từ 00:00 đến trước ${saved}, app bị giới hạn mở tự do và không tính hạn mức. Học lúc này vẫn tính vào mục tiêu. Đặt 00:00 nếu không muốn có giờ tự do.`}
      </Hint>
    </View>
  );
}

// ===================== App học chính (DESIGN 5.6) =====================

function StudyAppCard() {
  const { rules, settings, studyApp, saveSettings, accent } = useLockin();
  const mandatory = rules.filter((r) => r.type === 'MANDATORY');
  const chosen = mandatory.some((r) => r.packageName === settings?.primaryStudyApp) ? settings?.primaryStudyApp : null;
  const options = [{ pkg: null as string | null, text: 'Tự động (app học đầu tiên)' }, ...mandatory.map((r) => ({ pkg: r.packageName, text: r.label }))];

  return (
    <>
      <Hint>Mở bằng nút “Mở app học” ở tab Hôm nay, trên màn khóa và trong thông báo nhắc.</Hint>
      {mandatory.length === 0 ? (
        <Text style={[ui.muted, ui.gapTop]}>Chưa có app học. Chọn app “Bắt buộc” ở tab Quy tắc.</Text>
      ) : (
        options.map((o) => {
          const on = o.pkg === chosen;
          return (
            <Pressable
              key={o.pkg ?? 'auto'}
              style={styles.radioRow}
              onPress={() => !on && saveSettings({ primaryStudyApp: o.pkg }, `Đã lưu ✓ App học chính: ${o.text}`)}
              accessibilityRole="radio"
              accessibilityState={{ selected: on }}
              accessibilityLabel={o.text}
            >
              <View style={[styles.radio, on && { borderColor: accent }]}>{on && <View style={[styles.radioDot, { backgroundColor: accent }]} />}</View>
              <Text style={ui.label}>{o.text}</Text>
            </Pressable>
          );
        })
      )}
      {studyApp && <Hint>Đang dùng: {studyApp.label}</Hint>}
    </>
  );
}

// ===================== Mở khẩn cấp (DESIGN 5.7) =====================

function EmergencyCard() {
  const { settings, today, saveSettings, accent, guard, warnLocked } = useLockin();
  const saved = settings?.commitmentText ?? '';
  // Lưu xong, thẻ được dựng lại (key ở trên) nên ô nhập hiện đúng câu đã lưu.
  const [draft, setDraft] = useState(saved);
  if (!settings) return null;
  const valid = draft.trim() !== '';
  const dirty = valid && draft.trim() !== saved;
  // Đổi câu cam kết theo hướng nào cũng là nới luật (đổi thành "a" là mở khẩn cấp quá dễ).
  const commitBlocked = dirty && guard.locked;

  return (
    <>
      <Hint>
        Trên màn khóa có nút mở app đang bị chặn trong {settings.emergencyMinutes} phút. Muốn mở phải gõ lại đúng câu cam kết.
      </Hint>
      <Text style={[ui.label, ui.gapTop]}>Số lượt mỗi ngày</Text>
      <Segment
        options={[0, 1, 2].map((n) => ({ value: n, text: n === 0 ? 'Tắt' : `${n} lượt` }))}
        value={settings.emergencyPerDay}
        onChange={(n) => saveSettings({ emergencyPerDay: n }, `Đã lưu ✓ Mở khẩn cấp: ${n === 0 ? 'tắt' : `${n} lượt/ngày`}`)}
        color={accent}
        label="Số lượt mở khẩn cấp mỗi ngày"
        // Tăng số lượt là nới luật; giảm thì lúc nào cũng được.
        dimmed={guard.locked ? [0, 1, 2].filter((n) => n > settings.emergencyPerDay) : undefined}
        onDimmedPress={warnLocked}
      />
      {today && (
        <Hint>
          Hôm nay đã dùng {today.emergencyUsed} lượt, còn {today.emergencyLeft} lượt.
        </Hint>
      )}
      <Text style={[ui.label, ui.gapTop]}>Câu cam kết</Text>
      <View style={ui.row}>
        <TextInput
          style={[ui.input, ui.flex]}
          value={draft}
          onChangeText={setDraft}
          multiline
          autoCorrect={false}
          accessibilityLabel="Câu cam kết"
        />
        <Button
          text="Lưu"
          small
          color={accent}
          disabled={!dirty}
          dimmed={commitBlocked}
          onPress={() =>
            commitBlocked ? warnLocked() : saveSettings({ commitmentText: draft.trim() }, 'Đã lưu ✓ Câu cam kết')
          }
          accessibilityLabel="Lưu câu cam kết"
        />
      </View>
      <Hint color={!valid ? COLORS.red : dirty ? COLORS.orange : undefined}>
        {!valid
          ? 'Câu cam kết không được để trống.'
          : commitBlocked
            ? `Đổi câu cam kết là nới luật: học đủ ${guard.missingMin} phút nữa mới đổi được.`
            : dirty
              ? 'Chưa lưu.'
              : 'Đã lưu ✓'}
      </Hint>
    </>
  );
}

// ===================== Sao lưu (DESIGN 7, Phase 7) =====================

function BackupCard() {
  const { accent } = useLockin();
  const { busy, save, share, importFromFile } = useBackup();
  return (
    <>
      <Hint>
        Gỡ app là mất hết dữ liệu. Hãy xuất file sao lưu (Sổ ngày, quy tắc app, cài đặt) trước khi gỡ hoặc đổi máy.
      </Hint>
      <Button text="Lưu vào thư mục Download" color={accent} onPress={save} disabled={busy} style={ui.gapTop} />
      <Hint>File nằm ở My Files → Download → LockIn, gỡ app vẫn còn.</Hint>
      <Button text="Chia sẻ file sao lưu (Drive, Quick Share…)" kind="dark" onPress={share} disabled={busy} style={styles.gap8} />
      <Button text="Nhập từ file sao lưu…" kind="danger" onPress={importFromFile} disabled={busy} style={styles.gap8} />
      <Hint>Nhập sẽ THAY TOÀN BỘ dữ liệu hiện tại. Nhật ký gác cổng không nằm trong file sao lưu.</Hint>
    </>
  );
}

const styles = StyleSheet.create({
  permRow: { flexDirection: 'row', alignItems: 'center', gap: 10, paddingVertical: 8 },
  chips: { flexDirection: 'row', flexWrap: 'wrap', gap: 8, marginVertical: 10 },
  chip: { backgroundColor: COLORS.cardHigh, borderRadius: 16, paddingHorizontal: 14, paddingVertical: 8 },
  chipText: { color: COLORS.text, fontSize: 15, fontWeight: '600' },
  switchRow: { flexDirection: 'row', alignItems: 'center', gap: 12 },
  radioRow: { flexDirection: 'row', alignItems: 'center', gap: 12, paddingVertical: 10 },
  radio: { width: 22, height: 22, borderRadius: 11, borderWidth: 2, borderColor: COLORS.dim, alignItems: 'center', justifyContent: 'center' },
  radioDot: { width: 10, height: 10, borderRadius: 5 },
  gap8: { marginTop: 8 },
  lockStart: { marginTop: 16, paddingTop: 12, borderTopWidth: 1, borderTopColor: COLORS.border },
  dim: { opacity: 0.35 },
  navRow: { flexDirection: 'row', alignItems: 'center', gap: 10, backgroundColor: COLORS.card, borderRadius: 16, paddingHorizontal: 16, paddingVertical: 14, marginBottom: 10 },
  navTitle: { color: COLORS.text, fontSize: 17, fontWeight: '700' },
  navSummary: { color: COLORS.muted, fontSize: 13, marginTop: 3 },
  navArrow: { color: COLORS.muted, fontSize: 24, width: 22, textAlign: 'center' },
  pressed: { opacity: 0.7 },
  footerBox: { alignItems: 'center', marginTop: 18 },
  logo: { width: 72, height: 72 },
  footer: { textAlign: 'center', fontSize: 18, fontWeight: '800', marginTop: 6 },
  footerSmall: { textAlign: 'center', color: COLORS.dim, fontSize: 12, marginTop: 2 },
});
