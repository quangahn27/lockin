// Vòng tiến độ, biểu đồ cột 7 ngày và lịch tháng (DESIGN 8, Tab 1 và Tab 3).

import type { ReactNode } from 'react';
import { Pressable, StyleSheet, Text, View } from 'react-native';
import Svg, { Circle } from 'react-native-svg';

import { CALENDAR_HEADER, formatDate, minutesFloor, weekdayShort } from '../lib/format';
import type { DayLog } from '../lib/native';
import { dayKind, monthGrid, type DayKind } from '../lib/stats';
import { COLORS } from '../lib/theme';

// ===================== Vòng tiến độ =====================

export function ProgressRing(props: { progress: number; color: string; size?: number; stroke?: number; children?: ReactNode }) {
  const size = props.size ?? 220;
  const stroke = props.stroke ?? 16;
  const r = (size - stroke) / 2;
  const c = 2 * Math.PI * r;
  const p = Math.min(1, Math.max(0, props.progress));
  return (
    <View style={{ width: size, height: size }}>
      {/* Xoay -90 độ để vòng bắt đầu từ đỉnh (12 giờ) thay vì từ bên phải. */}
      <Svg width={size} height={size} style={{ transform: [{ rotate: '-90deg' }] }}>
        <Circle cx={size / 2} cy={size / 2} r={r} stroke="#1E1E1E" strokeWidth={stroke} fill="none" />
        {p > 0 && (
          <Circle
            cx={size / 2}
            cy={size / 2}
            r={r}
            stroke={props.color}
            strokeWidth={stroke}
            fill="none"
            strokeDasharray={`${c} ${c}`}
            strokeDashoffset={c * (1 - p)}
            strokeLinecap="round"
          />
        )}
      </Svg>
      <View style={[StyleSheet.absoluteFill, styles.center]}>{props.children}</View>
    </View>
  );
}

// ===================== Màu theo loại ngày =====================

export function kindColor(kind: DayKind, accent: string): string {
  switch (kind) {
    case 'met':
      return COLORS.green;
    case 'missed':
      return COLORS.red;
    case 'today':
      return accent;
    default:
      return '#2A2A2A';
  }
}

// ===================== Biểu đồ cột 7 ngày =====================

const CHART_H = 140;

/**
 * Mỗi cột: số phút đã học của một ngày. Vạch trắng ngang = mục tiêu của CHÍNH ngày đó (có cả nợ),
 * nên cột vượt vạch là ngày đạt.
 */
export function WeekChart(props: { items: { date: string; row: DayLog | null }[]; today: string; accent: string }) {
  const max = Math.max(1, ...props.items.flatMap(({ row }) => (row ? [row.targetMin, minutesFloor(row.studiedSec)] : [])));
  const scale = (min: number) => Math.round((Math.min(min, max) / max) * CHART_H);
  return (
    <View>
      <View style={styles.chart}>
        {props.items.map(({ date, row }) => {
          const kind = dayKind(date, row, props.today);
          const studied = row ? minutesFloor(row.studiedSec) : 0;
          return (
            <View
              key={date}
              style={styles.col}
              accessible
              accessibilityLabel={
                row ? `${formatDate(date)}: học ${studied}/${row.targetMin} phút` : `${formatDate(date)}: chưa có dữ liệu`
              }
            >
              <Text style={styles.colValue}>{row ? studied : '–'}</Text>
              <View style={styles.colTrack}>
                {row && studied > 0 && (
                  <View style={[styles.bar, { height: Math.max(3, scale(studied)), backgroundColor: kindColor(kind, props.accent) }]} />
                )}
                {row && <View style={[styles.targetLine, { bottom: scale(row.targetMin) }]} />}
              </View>
              <Text style={[styles.colLabel, date === props.today && { color: COLORS.text, fontWeight: '700' }]}>
                {weekdayShort(date)}
              </Text>
              <Text style={styles.colDate}>{formatDate(date, false)}</Text>
            </View>
          );
        })}
      </View>
      <View style={[styles.legendRow, styles.legendTop]}>
        <View style={styles.legendLine} />
        <Text style={styles.legendText}>Mục tiêu của ngày (gồm nợ)</Text>
      </View>
    </View>
  );
}

// ===================== Lịch tháng =====================

export function MonthCalendar(props: {
  month: string;
  days: Map<string, DayLog>;
  today: string;
  accent: string;
  selected: string | null;
  onSelect: (date: string) => void;
}) {
  return (
    <View>
      <View style={styles.weekRow}>
        {CALENDAR_HEADER.map((h) => (
          <Text key={h} style={styles.weekHead}>
            {h}
          </Text>
        ))}
      </View>
      {monthGrid(props.month).map((week, i) => (
        <View key={i} style={styles.weekRow}>
          {week.map((date, j) => {
            if (!date) return <View key={j} style={styles.cell} />;
            const row = props.days.get(date) ?? null;
            const kind = dayKind(date, row, props.today);
            const filled = kind === 'met' || kind === 'missed';
            const isSelected = date === props.selected;
            return (
              <Pressable
                key={date}
                style={styles.cell}
                onPress={() => props.onSelect(date)}
                accessibilityRole="button"
                accessibilityLabel={`${formatDate(date)}: ${KIND_TEXT[kind]}`}
                accessibilityState={{ selected: isSelected }}
              >
                <View
                  style={[
                    styles.dayDot,
                    filled && { backgroundColor: kindColor(kind, props.accent) },
                    kind === 'today' && { borderWidth: 2, borderColor: props.accent },
                    isSelected && styles.selected,
                  ]}
                >
                  <Text
                    style={[
                      styles.dayText,
                      filled && { color: '#000000', fontWeight: '700' },
                      (kind === 'future' || kind === 'none') && { color: kind === 'future' ? '#3A3A3A' : '#666666' },
                    ]}
                  >
                    {Number(date.slice(8))}
                  </Text>
                </View>
              </Pressable>
            );
          })}
        </View>
      ))}
      <View style={[styles.legendRow, styles.legendTop]}>
        <Legend color={COLORS.green} text="Đạt" />
        <Legend color={COLORS.red} text="Không đạt" />
        <Legend color={props.accent} text="Hôm nay" ring />
        <Legend color="#666666" text="Chưa có dữ liệu" ring />
      </View>
    </View>
  );
}

const KIND_TEXT: Record<DayKind, string> = {
  met: 'đạt',
  missed: 'không đạt',
  today: 'hôm nay, chưa đạt',
  none: 'chưa có dữ liệu',
  future: 'chưa tới',
};

function Legend(props: { color: string; text: string; ring?: boolean }) {
  return (
    <View style={styles.legendItem}>
      <View style={[styles.legendDot, props.ring ? { borderWidth: 2, borderColor: props.color } : { backgroundColor: props.color }]} />
      <Text style={styles.legendText}>{props.text}</Text>
    </View>
  );
}

const styles = StyleSheet.create({
  center: { alignItems: 'center', justifyContent: 'center' },
  chart: { flexDirection: 'row', alignItems: 'flex-end', gap: 6 },
  col: { flex: 1, alignItems: 'center' },
  colValue: { color: COLORS.textSoft, fontSize: 12, marginBottom: 4 },
  colTrack: { height: CHART_H, width: '100%', justifyContent: 'flex-end', alignItems: 'center' },
  bar: { width: '70%', borderTopLeftRadius: 6, borderTopRightRadius: 6 },
  targetLine: { position: 'absolute', left: 0, right: 0, height: 2, backgroundColor: '#FFFFFF', opacity: 0.85 },
  colLabel: { color: COLORS.muted, fontSize: 12, marginTop: 6 },
  colDate: { color: COLORS.dim, fontSize: 10 },
  weekRow: { flexDirection: 'row' },
  weekHead: { flex: 1, textAlign: 'center', color: COLORS.muted, fontSize: 12, marginBottom: 6 },
  cell: { flex: 1, aspectRatio: 1, alignItems: 'center', justifyContent: 'center' },
  dayDot: { width: 36, height: 36, borderRadius: 18, alignItems: 'center', justifyContent: 'center' },
  dayText: { color: COLORS.text, fontSize: 14 },
  selected: { borderWidth: 2, borderColor: '#FFFFFF' },
  legendRow: { flexDirection: 'row', flexWrap: 'wrap', alignItems: 'center', gap: 12 },
  legendTop: { marginTop: 12 },
  legendItem: { flexDirection: 'row', alignItems: 'center', gap: 6 },
  legendDot: { width: 12, height: 12, borderRadius: 6 },
  legendLine: { width: 16, height: 2, backgroundColor: '#FFFFFF' },
  legendText: { color: COLORS.muted, fontSize: 12 },
});
