// Màu của giao diện (DESIGN 8): nền AMOLED đen, màu chủ đạo đổi theo trạng thái trong ngày.
// Hàm dayStatus là hàm THUẦN, có unit test (theme.test.ts).

export const COLORS = {
  bg: '#000000',
  card: '#111111',
  cardHigh: '#1C1C1C',
  border: '#222222',
  text: '#FFFFFF',
  textSoft: '#CCCCCC',
  muted: '#9E9E9E',
  dim: '#666666',
  green: '#2ECC71',
  orange: '#FF8A00',
  red: '#FF5252',
  blue: '#4FC3F7',
  pink: '#F06292',
} as const;

/**
 * Trạng thái trong ngày:
 *  - met:    đã đủ mục tiêu → xanh lá
 *  - behind: chưa đủ → cam
 *  - late:   chưa đủ VÀ đã qua mốc nhắc cuối cùng trong ngày → đỏ
 */
export type DayStatus = 'met' | 'behind' | 'late';

/**
 * Mốc "muộn" khi không có giờ nhắc nào.
 * LƯU Ý: định nghĩa màu Đỏ đang là ĐỀ XUẤT (DESIGN 8), chưa được chủ dự án chốt. Muốn đổi thì chỉ sửa
 * hàm dayStatus và hằng số này.
 */
export const LATE_WITHOUT_REMINDERS = '22:00';

/** '21:30' → 1290 (số phút tính từ 00:00). */
export function minutesOf(hhmm: string): number {
  const [h, m] = hhmm.split(':').map(Number);
  return h * 60 + m;
}

/** Số phút từ 00:00 tới [date] theo giờ của máy. */
export function minutesNow(date: Date = new Date()): number {
  return date.getHours() * 60 + date.getMinutes();
}

/** Trạng thái trong ngày (DESIGN 8). [nowMin]: số phút từ 00:00 tới bây giờ. */
export function dayStatus(met: boolean, reminderTimes: string[], nowMin: number): DayStatus {
  if (met) return 'met';
  const last = reminderTimes.length > 0 ? Math.max(...reminderTimes.map(minutesOf)) : minutesOf(LATE_WITHOUT_REMINDERS);
  return nowMin >= last ? 'late' : 'behind';
}

/** Màu chủ đạo theo trạng thái. */
export function accentOf(status: DayStatus): string {
  return status === 'met' ? COLORS.green : status === 'late' ? COLORS.red : COLORS.orange;
}
