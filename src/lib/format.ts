// Định dạng số, ngày, giờ để hiển thị (tiếng Việt).

export function pad(n: number): string {
  return String(n).padStart(2, '0');
}

/** 725 giây → "12 phút 05 giây". */
export function formatDuration(totalSec: number): string {
  const s = Math.max(0, Math.floor(totalSec));
  const h = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60);
  const sec = s % 60;
  if (h > 0) return `${h} giờ ${pad(m)} phút`;
  return `${m} phút ${pad(sec)} giây`;
}

/** Số giây → số phút (làm tròn xuống) để hiện "12/30 phút". */
export function minutesFloor(sec: number): number {
  return Math.floor(Math.max(0, sec) / 60);
}

/** Số phút còn thiếu, làm tròn LÊN (giống màn khóa và thông báo: thiếu 9 phút 30 giây là thiếu 10 phút). */
export function missingMinutes(targetMin: number, studiedSec: number): number {
  return Math.max(0, Math.ceil((targetMin * 60 - studiedSec) / 60));
}

/** '2026-12-17' → '17/12/2026' (hoặc '17/12' nếu không cần năm). */
export function formatDate(date: string, withYear = true): string {
  const [y, m, d] = date.split('-');
  return withYear ? `${d}/${m}/${y}` : `${d}/${m}`;
}

const WEEKDAYS = ['Chủ Nhật', 'Thứ Hai', 'Thứ Ba', 'Thứ Tư', 'Thứ Năm', 'Thứ Sáu', 'Thứ Bảy'];
const WEEKDAYS_SHORT = ['CN', 'T2', 'T3', 'T4', 'T5', 'T6', 'T7'];

function weekdayIndex(date: string): number {
  const [y, m, d] = date.split('-').map(Number);
  return new Date(Date.UTC(y, m - 1, d)).getUTCDay();
}

/** '2026-12-17' → 'Thứ Năm'. */
export function weekdayName(date: string): string {
  return WEEKDAYS[weekdayIndex(date)];
}

/** '2026-12-17' → 'T5'. */
export function weekdayShort(date: string): string {
  return WEEKDAYS_SHORT[weekdayIndex(date)];
}

/** Nhãn cột của lịch tháng, bắt đầu từ Thứ Hai. */
export const CALENDAR_HEADER = ['T2', 'T3', 'T4', 'T5', 'T6', 'T7', 'CN'];

/** '2026-12' → 'Tháng 12/2026'. */
export function formatMonth(month: string): string {
  const [y, m] = month.split('-');
  return `Tháng ${Number(m)}/${y}`;
}

/** Mili giây → '17/12 14:05'. */
export function formatDateTime(ms: number, withSeconds = false): string {
  const d = new Date(ms);
  const time = `${pad(d.getHours())}:${pad(d.getMinutes())}${withSeconds ? `:${pad(d.getSeconds())}` : ''}`;
  return `${pad(d.getDate())}/${pad(d.getMonth() + 1)} ${time}`;
}

/** Mili giây → '14:05'. */
export function formatTime(ms: number): string {
  const d = new Date(ms);
  return `${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

/** "7:05" → "07:05"; giờ sai thì trả về null. */
export function normalizeTime(text: string): string | null {
  const m = /^(\d{1,2}):(\d{2})$/.exec(text.trim());
  if (!m) return null;
  const h = Number(m[1]);
  const min = Number(m[2]);
  if (h > 23 || min > 59) return null;
  return `${pad(h)}:${pad(min)}`;
}

/**
 * Lỗi từ Kotlin tới TypeScript có dạng "Call to function '...' has been rejected. → Caused by:
 * java.lang.IllegalArgumentException: <thông báo tiếng Việt>". Chỉ lấy phần thông báo để hiện cho người dùng.
 */
export function errorText(e: unknown): string {
  let msg = e instanceof Error ? e.message : String(e);
  const i = msg.lastIndexOf('Caused by:');
  if (i >= 0) msg = msg.slice(i + 'Caused by:'.length);
  return msg.replace(/^\s*(Error:\s*)?([\w.$]+(Exception|Error):\s*)?/, '').trim();
}
