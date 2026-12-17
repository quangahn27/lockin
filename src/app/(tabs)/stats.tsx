import { useMemo, useState } from 'react';
import { Pressable, StyleSheet, Text, View } from 'react-native';

import { MonthCalendar, WeekChart } from '../../components/charts';
import { Card, Hint, Screen, ui } from '../../components/ui';
import { formatDate, formatMonth, minutesFloor, weekdayName } from '../../lib/format';
import { addMonths, bestStreak, currentStreak, isMet, lastDays, monthOf, monthTotalSec } from '../../lib/stats';
import { useLockin } from '../../lib/store';
import { COLORS } from '../../lib/theme';

// TAB 3 – LỊCH SỬ (DESIGN 8, 5.9): streak, best streak, tổng phút trong tháng, biểu đồ 7 ngày, lịch tháng.
// Mọi con số đều TÍNH LẠI từ Sổ ngày mỗi lần hiển thị (nguyên tắc 4: không lưu thứ tính lại được).
export default function StatsScreen() {
  const { today, days, accent } = useLockin();
  const [month, setMonth] = useState<string | null>(null);
  const [selected, setSelected] = useState<string | null>(null);

  const byDate = useMemo(() => new Map(days.map((d) => [d.date, d])), [days]);

  if (!today) {
    return (
      <Screen tabs title="Lịch sử">
        <Text style={ui.muted}>Đang đọc Sổ…</Text>
      </Screen>
    );
  }

  const shownMonth = month ?? monthOf(today.date);
  const firstMonth = days.length > 0 ? monthOf(days[0].date) : shownMonth;
  const streak = currentStreak(days, today.date);
  const best = bestStreak(days);
  const monthMin = minutesFloor(monthTotalSec(days, shownMonth));
  const metInMonth = days.filter((d) => monthOf(d.date) === shownMonth && isMet(d)).length;
  const sel = selected ? (byDate.get(selected) ?? null) : null;

  return (
    <Screen tabs title="Lịch sử">
      <View style={styles.statRow}>
        <Stat label="Streak hiện tại" value={streak} unit="ngày" color={accent} icon="🔥" />
        <Stat label="Best streak" value={best} unit="ngày" color={COLORS.text} icon="🏆" />
      </View>
      <Card>
        <Text style={ui.muted}>Tổng thời gian học · {formatMonth(shownMonth)}</Text>
        <Text style={styles.monthTotal}>
          {monthMin} <Text style={styles.unit}>phút</Text>
        </Text>
        <Hint>{metInMonth} ngày đạt mục tiêu trong tháng</Hint>
      </Card>

      <Card title="7 ngày gần nhất">
        <WeekChart items={lastDays(days, today.date, 7)} today={today.date} accent={accent} />
      </Card>

      <Card>
        <View style={styles.monthNav}>
          <NavButton text="‹" label="Tháng trước" disabled={shownMonth <= firstMonth} onPress={() => setMonth(addMonths(shownMonth, -1))} />
          <Text style={styles.monthTitle}>{formatMonth(shownMonth)}</Text>
          <NavButton
            text="›"
            label="Tháng sau"
            disabled={shownMonth >= monthOf(today.date)}
            onPress={() => setMonth(addMonths(shownMonth, 1))}
          />
        </View>
        <MonthCalendar
          month={shownMonth}
          days={byDate}
          today={today.date}
          accent={accent}
          selected={selected}
          onSelect={(d) => setSelected(d === selected ? null : d)}
        />
        {selected && (
          <View style={styles.detail}>
            <Text style={ui.label}>
              {weekdayName(selected)}, {formatDate(selected)}
            </Text>
            {sel ? (
              <>
                <Text style={[styles.detailBig, { color: isMet(sel) ? COLORS.green : selected === today.date ? accent : COLORS.red }]}>
                  Học {minutesFloor(sel.studiedSec)}/{sel.targetMin} phút {isMet(sel) ? '✓' : ''}
                </Text>
                <Hint>
                  Mục tiêu gốc {sel.baseMin} phút{sel.targetMin > sel.baseMin ? ` + ${sel.targetMin - sel.baseMin} phút nợ` : ''}
                  {sel.emergencyUsed > 0 ? ` · mở khẩn cấp ${sel.emergencyUsed} lần` : ''}
                  {selected === today.date ? ' · hôm nay, chưa kết thúc' : ''}
                </Hint>
              </>
            ) : (
              <Hint>{selected > today.date ? 'Ngày chưa tới.' : 'Chưa có dữ liệu (trước khi cài LockIn).'}</Hint>
            )}
          </View>
        )}
      </Card>
    </Screen>
  );
}

function Stat(props: { label: string; value: number; unit: string; color: string; icon: string }) {
  return (
    <View style={styles.stat} accessible accessibilityLabel={`${props.label}: ${props.value} ${props.unit}`}>
      <Text style={ui.muted}>
        {props.icon} {props.label}
      </Text>
      <Text style={[styles.statValue, { color: props.color }]}>
        {props.value} <Text style={styles.unit}>{props.unit}</Text>
      </Text>
    </View>
  );
}

function NavButton(props: { text: string; label: string; disabled: boolean; onPress: () => void }) {
  return (
    <Pressable
      style={[styles.navButton, props.disabled && styles.disabled]}
      disabled={props.disabled}
      onPress={props.onPress}
      accessibilityRole="button"
      accessibilityLabel={props.label}
    >
      <Text style={styles.navText}>{props.text}</Text>
    </Pressable>
  );
}

const styles = StyleSheet.create({
  statRow: { flexDirection: 'row', gap: 12, marginBottom: 14 },
  stat: { flex: 1, backgroundColor: COLORS.card, borderRadius: 16, padding: 16 },
  statValue: { fontSize: 34, fontWeight: '800', marginTop: 4 },
  unit: { fontSize: 16, fontWeight: '600', color: COLORS.muted },
  monthTotal: { color: COLORS.text, fontSize: 34, fontWeight: '800', marginTop: 4 },
  monthNav: { flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', marginBottom: 10 },
  monthTitle: { color: COLORS.text, fontSize: 18, fontWeight: '700' },
  navButton: { width: 44, height: 44, borderRadius: 22, backgroundColor: COLORS.cardHigh, alignItems: 'center', justifyContent: 'center' },
  navText: { color: COLORS.text, fontSize: 24, marginTop: -2 },
  disabled: { opacity: 0.3 },
  detail: { marginTop: 14, paddingTop: 12, borderTopWidth: 1, borderTopColor: COLORS.border },
  detailBig: { fontSize: 20, fontWeight: '800', marginTop: 4 },
});
