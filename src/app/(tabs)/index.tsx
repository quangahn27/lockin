import { router } from 'expo-router';
import { useState } from 'react';
import { Pressable, StyleSheet, Text, View } from 'react-native';

import { ProgressRing } from '../../components/charts';
import { Button, Card, Hint, Screen, ui } from '../../components/ui';
import { errorText, formatDate, formatDateTime, formatTime, minutesFloor, missingMinutes, weekdayName } from '../../lib/format';
import { beforeLockStart } from '../../lib/guard';
import { LockinCore } from '../../lib/native';
import { hasCritical } from '../../lib/permissions';
import { currentStreak } from '../../lib/stats';
import { useLockin } from '../../lib/store';
import { COLORS, minutesNow, minutesOf } from '../../lib/theme';

// TAB 1 – HÔM NAY (DESIGN 8): ngày, streak, vòng tiến độ, nút mở app học, các mốc nhắc trong ngày.
export default function TodayScreen() {
  const { today, days, settings, accent, status, studyApp, perm, gate, readError, lastSync, refresh, showToast } =
    useLockin();
  const [syncing, setSyncing] = useState(false);

  const sync = async () => {
    setSyncing(true);
    await refresh();
    setSyncing(false);
  };

  const openStudy = () => {
    if (!studyApp) return;
    try {
      LockinCore.launchApp(studyApp.packageName);
    } catch (e) {
      showToast(errorText(e), 'error');
    }
  };

  if (!today) {
    return (
      <Screen tabs title="Hôm nay">
        <Text style={ui.muted}>{readError ?? 'Đang đọc Sổ…'}</Text>
      </Screen>
    );
  }

  const streak = currentStreak(days, today.date);
  const studiedMin = minutesFloor(today.studiedSec);
  const missing = missingMinutes(today.targetMin, today.studiedSec);
  const progress = today.targetMin > 0 ? today.studiedSec / (today.targetMin * 60) : 1;
  const gateOff = perm ? !hasCritical(perm) : false;
  // Giờ tự do (DESIGN 5.11): tính theo giờ của lần đọc gần nhất (mỗi 5 giây).
  const freeTime = settings && lastSync ? beforeLockStart(settings.lockStartTime, minutesNow(new Date(lastSync))) : false;

  return (
    <Screen
      tabs
      title="Hôm nay"
      right={
        <View style={[styles.streak, { borderColor: streak > 0 ? accent : COLORS.border }]} accessibilityLabel={`Streak ${streak} ngày`}>
          <Text style={styles.streakText}>🔥 {streak}</Text>
        </View>
      }
    >
      <Text style={styles.date}>
        {weekdayName(today.date)}, {formatDate(today.date)}
      </Text>

      {gateOff && (
        <Pressable onPress={() => router.push('/onboarding')} accessibilityRole="button">
          <Card accent={COLORS.red}>
            <Text style={styles.warnTitle}>⚠ LockIn chưa đủ quyền</Text>
            <Text style={ui.label}>
              {!perm?.overlay
                ? 'Chưa bật “Hiển thị trên ứng dụng khác”: gác cổng không hiện được màn khóa.'
                : 'Chưa có quyền Truy cập dữ liệu sử dụng: không đo được thời gian học.'}
            </Text>
            <Hint color={COLORS.red}>Chạm để xem hướng dẫn bật quyền ›</Hint>
          </Card>
        </Pressable>
      )}
      {readError && <Text style={ui.error}>{readError}</Text>}

      <Card style={styles.center}>
        <ProgressRing progress={progress} color={accent}>
          <Text style={[styles.ringBig, { color: accent }]}>{studiedMin}</Text>
          <Text style={styles.ringSmall}>/ {today.targetMin} phút</Text>
        </ProgressRing>
        <Text style={[styles.status, { color: accent }]}>
          {today.met ? 'Đã đủ mục tiêu ✓' : `Còn thiếu ${missing} phút`}
        </Text>
        <Text style={ui.label}>
          Mục tiêu hôm nay {today.targetMin} phút{today.debtMin > 0 ? ` (gồm ${today.debtMin} phút nợ)` : ''}
        </Text>
        {status === 'late' && <Hint color={COLORS.red}>Đã qua giờ nhắc cuối cùng trong ngày.</Hint>}
        {freeTime && settings && <Hint>Trước {settings.lockStartTime}: app bị giới hạn chưa khóa.</Hint>}
        <Pressable onPress={sync} style={styles.sync} accessibilityRole="button" accessibilityLabel="Đồng bộ số phút học">
          <Text style={styles.syncText}>
            {syncing ? 'Đang đồng bộ…' : `↻ Đồng bộ${lastSync ? ` · ${formatTime(lastSync)}` : ''}`}
          </Text>
        </Pressable>
      </Card>

      {studyApp ? (
        <Button text={`Mở app học · ${studyApp.label}`} color={accent} onPress={openStudy} style={styles.studyButton} />
      ) : (
        <Card>
          <Text style={ui.label}>Chưa có app học nào.</Text>
          <Hint>Vào tab Quy tắc, chọn app học là “Bắt buộc”.</Hint>
          <Button text="Chọn app học" kind="dark" small onPress={() => router.navigate('/rules')} style={ui.gapTop} />
        </Card>
      )}

      <Card title="Mốc nhắc hôm nay">
        <ReminderList times={settings?.reminderTimes ?? []} met={today.met} nextAt={gate?.nextReminderAt ?? null} />
      </Card>

      {settings && (
        <Text style={styles.footer}>
          Mở khẩn cấp hôm nay: còn {today.emergencyLeft}/{settings.emergencyPerDay} lượt
        </Text>
      )}
    </Screen>
  );
}

function ReminderList(props: { times: string[]; met: boolean; nextAt: number | null }) {
  if (props.times.length === 0) {
    return <Text style={ui.muted}>Chưa đặt giờ nhắc. Thêm ở tab Cài đặt.</Text>;
  }
  const now = minutesNow();
  const nextToday = props.times.find((t) => minutesOf(t) > now) ?? null;
  return (
    <View>
      {props.times.map((t) => {
        const passed = minutesOf(t) <= now;
        const isNext = t === nextToday;
        return (
          <View key={t} style={styles.reminderRow}>
            <Text style={[styles.reminderTime, passed && styles.passed, isNext && { color: COLORS.text }]}>{t}</Text>
            <Text style={[ui.muted, isNext && { color: COLORS.textSoft }]}>
              {passed ? 'đã qua' : isNext ? (props.met ? 'sắp tới · đã đủ nên sẽ không nhắc' : 'sắp tới') : 'chưa tới'}
            </Text>
          </View>
        );
      })}
      {props.nextAt && <Hint>Lần nhắc kế tiếp: {formatDateTime(props.nextAt)}</Hint>}
    </View>
  );
}

const styles = StyleSheet.create({
  date: { color: COLORS.muted, fontSize: 16, marginTop: -8, marginBottom: 14 },
  streak: { borderWidth: 1, borderRadius: 20, paddingHorizontal: 14, paddingVertical: 6 },
  streakText: { color: COLORS.text, fontSize: 18, fontWeight: '800' },
  warnTitle: { color: COLORS.red, fontSize: 16, fontWeight: '800', marginBottom: 4 },
  center: { alignItems: 'center' },
  ringBig: { fontSize: 56, fontWeight: '800' },
  ringSmall: { color: COLORS.muted, fontSize: 16, marginTop: -4 },
  status: { fontSize: 22, fontWeight: '800', marginTop: 14, marginBottom: 4 },
  sync: { marginTop: 12, paddingVertical: 6, paddingHorizontal: 12 },
  syncText: { color: COLORS.muted, fontSize: 13 },
  studyButton: { marginBottom: 14, paddingVertical: 18 },
  reminderRow: { flexDirection: 'row', alignItems: 'center', gap: 14, paddingVertical: 6 },
  reminderTime: { color: COLORS.textSoft, fontSize: 18, fontWeight: '700', width: 64 },
  passed: { color: COLORS.dim, textDecorationLine: 'line-through' },
  footer: { color: COLORS.dim, fontSize: 13, textAlign: 'center' },
});
