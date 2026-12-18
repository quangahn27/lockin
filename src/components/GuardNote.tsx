// Dòng giải thích luật "chưa đủ mục tiêu thì không được nới luật" (DESIGN 5.12, bản 6), ở đầu tab Quy tắc và
// tab Cài đặt. Đủ mục tiêu thì không hiện gì.

import { StyleSheet, Text } from 'react-native';

import { formatTime } from '../lib/format';
import type { Guard } from '../lib/guard';
import { COLORS } from '../lib/theme';
import { Card, Hint, ui } from './ui';

export function GuardNote({ guard }: { guard: Guard }) {
  if (guard.missingMin === 0) return null; // đã đủ mục tiêu: đổi gì cũng được
  if (guard.undoUntilMs != null) {
    return (
      <Card accent={COLORS.orange} style={styles.card}>
        <Text style={ui.label}>Hoàn tác được đến {formatTime(guard.undoUntilMs)}</Text>
        <Hint>
          Lần siết luật vừa làm đổi lại được như cũ trong 10 phút (phòng khi đặt nhầm). Nới lỏng hơn lúc trước thì vẫn
          phải học đủ {guard.missingMin} phút nữa.
        </Hint>
      </Card>
    );
  }
  return (
    <Card accent={COLORS.orange} style={styles.card}>
      <Text style={ui.label}>Chưa đủ mục tiêu hôm nay: còn thiếu {guard.missingMin} phút</Text>
      <Hint>Lúc này chỉ siết luật được. Lựa chọn bị làm mờ là nới luật: học đủ rồi mới đổi được.</Hint>
    </Card>
  );
}

const styles = StyleSheet.create({ card: { paddingVertical: 12, marginBottom: 10 } });
