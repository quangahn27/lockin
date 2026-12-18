// Các mảnh giao diện dùng chung: khung màn hình, thẻ, nút, nút chọn nhiều phần.

import type { ReactNode } from 'react';
import {
  KeyboardAvoidingView,
  Pressable,
  ScrollView,
  StyleSheet,
  Text,
  View,
  type StyleProp,
  type ViewStyle,
} from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { COLORS } from '../lib/theme';

/**
 * Khung của một màn hình có cuộn. Có KeyboardAvoidingView: khi bàn phím hiện, vùng cuộn thu ngắn lại
 * để ô đang gõ không bị bàn phím che (lỗi thấy ở Phase 5).
 */
export function Screen(props: { children: ReactNode; title?: string; right?: ReactNode; tabs?: boolean }) {
  return (
    <SafeAreaView style={styles.screen} edges={props.tabs ? ['top'] : ['top', 'bottom']}>
      <KeyboardAvoidingView style={styles.flex} behavior="padding">
        <ScrollView contentContainerStyle={styles.content} keyboardShouldPersistTaps="handled">
          {props.title && (
            <View style={styles.titleRow}>
              <Text style={styles.title}>{props.title}</Text>
              {props.right}
            </View>
          )}
          {props.children}
        </ScrollView>
      </KeyboardAvoidingView>
    </SafeAreaView>
  );
}

export function Card(props: { children: ReactNode; title?: string; style?: StyleProp<ViewStyle>; accent?: string }) {
  return (
    <View style={[styles.card, props.accent ? { borderColor: props.accent, borderWidth: 1 } : null, props.style]}>
      {props.title && <Text style={styles.cardTitle}>{props.title}</Text>}
      {props.children}
    </View>
  );
}

/**
 * Mục THU GỌN ĐƯỢC (bản 7, DESIGN 8): đóng thì chỉ hiện tên + một dòng tóm tắt, chạm để mở phần chỉnh.
 * Màn hình cha giữ "mục nào đang mở" để mỗi lúc chỉ mở một mục, nhờ vậy Tab Cài đặt không còn dài.
 */
export function Section(props: {
  title: string;
  summary?: string;
  /** Màu dòng tóm tắt, ví dụ đỏ khi thiếu quyền. */
  summaryColor?: string;
  open: boolean;
  onToggle: () => void;
  accent?: string;
  children: ReactNode;
}) {
  return (
    <View style={[styles.card, styles.sectionCard, props.accent ? { borderColor: props.accent, borderWidth: 1 } : null]}>
      <Pressable
        style={({ pressed }) => [styles.sectionHead, pressed && styles.pressed]}
        onPress={props.onToggle}
        accessibilityRole="button"
        accessibilityState={{ expanded: props.open }}
        accessibilityLabel={props.summary ? `${props.title}, ${props.summary}` : props.title}
      >
        <View style={styles.flex}>
          <Text style={styles.sectionTitle}>{props.title}</Text>
          {props.summary ? (
            <Text style={[styles.sectionSummary, props.summaryColor ? { color: props.summaryColor } : null]} numberOfLines={1}>
              {props.summary}
            </Text>
          ) : null}
        </View>
        <Text style={styles.chevron}>{props.open ? '▴' : '▾'}</Text>
      </Pressable>
      {props.open && <View style={styles.sectionBody}>{props.children}</View>}
    </View>
  );
}

/** Nhãn nhỏ có màu, ví dụ "Bắt buộc" / "Giới hạn" ở Tab Quy tắc. */
export function Badge(props: { text: string; color: string }) {
  return (
    <View style={[styles.badge, { borderColor: props.color }]}>
      <Text style={[styles.badgeText, { color: props.color }]}>{props.text}</Text>
    </View>
  );
}

type ButtonKind = 'primary' | 'dark' | 'danger';

export function Button(props: {
  text: string;
  onPress: () => void;
  kind?: ButtonKind;
  color?: string;
  disabled?: boolean;
  /**
   * Làm mờ giống [disabled] nhưng VẪN chạm được: dùng cho lựa chọn nới luật khi chưa đủ mục tiêu (DESIGN 5.12),
   * chạm vào thì [onPress] báo lý do thay vì im lặng.
   */
  dimmed?: boolean;
  small?: boolean;
  style?: StyleProp<ViewStyle>;
  accessibilityLabel?: string;
}) {
  const kind = props.kind ?? 'primary';
  const bg = kind === 'primary' ? (props.color ?? COLORS.orange) : kind === 'danger' ? '#2A1010' : '#222222';
  const fg = kind === 'primary' ? '#000000' : kind === 'danger' ? COLORS.red : COLORS.text;
  return (
    <Pressable
      style={({ pressed }) => [
        props.small ? styles.smallButton : styles.button,
        { backgroundColor: bg },
        (props.disabled || props.dimmed) && styles.disabled,
        pressed && !props.disabled && styles.pressed,
        props.style,
      ]}
      disabled={props.disabled}
      onPress={props.onPress}
      accessibilityRole="button"
      accessibilityLabel={props.accessibilityLabel ?? props.text}
      accessibilityState={{ disabled: !!props.disabled || !!props.dimmed }}
    >
      <Text style={[props.small ? styles.smallButtonText : styles.buttonText, { color: fg }]}>{props.text}</Text>
    </Pressable>
  );
}

/**
 * Nút chọn một trong nhiều lựa chọn (ví dụ Thường / Bắt buộc / Giới hạn).
 * [dimmed]: các lựa chọn bị làm mờ (nới luật khi chưa đủ mục tiêu, DESIGN 5.12); chạm vào thì gọi [onDimmedPress]
 * để báo lý do, không đổi gì.
 */
export function Segment<T extends string | number>(props: {
  options: { value: T; text: string }[];
  value: T;
  onChange: (v: T) => void;
  color?: string;
  label?: string;
  dimmed?: T[];
  onDimmedPress?: (v: T) => void;
}) {
  return (
    <View style={styles.segment}>
      {props.options.map((o) => {
        const on = o.value === props.value;
        const dim = !on && (props.dimmed?.includes(o.value) ?? false);
        return (
          <Pressable
            key={String(o.value)}
            style={[styles.segmentItem, on && { backgroundColor: props.color ?? COLORS.orange }, dim && styles.disabled]}
            onPress={() => {
              if (on) return;
              if (dim) props.onDimmedPress?.(o.value);
              else props.onChange(o.value);
            }}
            accessibilityRole="button"
            accessibilityLabel={props.label ? `${props.label}: ${o.text}` : o.text}
            accessibilityState={{ selected: on, disabled: dim }}
          >
            <Text style={[styles.segmentText, on && styles.segmentTextOn]}>{o.text}</Text>
          </Pressable>
        );
      })}
    </View>
  );
}

export function Hint(props: { children: ReactNode; color?: string }) {
  return <Text style={[styles.hint, props.color ? { color: props.color } : null]}>{props.children}</Text>;
}

export const ui = StyleSheet.create({
  label: { color: COLORS.text, fontSize: 15 },
  muted: { color: COLORS.muted, fontSize: 14 },
  input: {
    backgroundColor: COLORS.cardHigh,
    color: COLORS.text,
    borderRadius: 12,
    paddingHorizontal: 14,
    paddingVertical: 10,
    fontSize: 16,
  },
  row: { flexDirection: 'row', alignItems: 'center', gap: 10 },
  flex: { flex: 1 },
  gapTop: { marginTop: 14 },
  error: { color: COLORS.red, fontSize: 14, marginBottom: 12 },
});

const styles = StyleSheet.create({
  screen: { flex: 1, backgroundColor: COLORS.bg },
  flex: { flex: 1 },
  content: { padding: 16, paddingBottom: 40 },
  titleRow: { flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', marginBottom: 14 },
  title: { color: COLORS.text, fontSize: 30, fontWeight: '800' },
  card: { backgroundColor: COLORS.card, borderRadius: 16, padding: 16, marginBottom: 14 },
  cardTitle: { color: COLORS.text, fontSize: 18, fontWeight: '700', marginBottom: 10 },
  sectionCard: { padding: 0, marginBottom: 10 },
  sectionHead: { flexDirection: 'row', alignItems: 'center', gap: 10, paddingHorizontal: 16, paddingVertical: 14 },
  sectionTitle: { color: COLORS.text, fontSize: 17, fontWeight: '700' },
  sectionSummary: { color: COLORS.muted, fontSize: 13, marginTop: 3 },
  sectionBody: { paddingHorizontal: 16, paddingBottom: 16 },
  chevron: { color: COLORS.muted, fontSize: 20, width: 22, textAlign: 'center' },
  badge: { borderWidth: 1, borderRadius: 8, paddingHorizontal: 8, paddingVertical: 3 },
  badgeText: { fontSize: 12, fontWeight: '700' },
  button: { borderRadius: 14, paddingVertical: 14, paddingHorizontal: 16, alignItems: 'center' },
  buttonText: { fontSize: 16, fontWeight: '700' },
  smallButton: { borderRadius: 10, paddingVertical: 9, paddingHorizontal: 14, alignItems: 'center' },
  smallButtonText: { fontSize: 14, fontWeight: '700' },
  disabled: { opacity: 0.35 },
  pressed: { opacity: 0.7 },
  segment: { flexDirection: 'row', backgroundColor: COLORS.cardHigh, borderRadius: 10, padding: 3, marginTop: 8 },
  segmentItem: { flex: 1, paddingVertical: 8, borderRadius: 8, alignItems: 'center' },
  segmentText: { color: COLORS.muted, fontSize: 13, fontWeight: '600' },
  segmentTextOn: { color: '#000000' },
  hint: { color: '#777777', fontSize: 12, marginTop: 6 },
});
