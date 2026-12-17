// Thống kê tính từ Sổ ngày (DESIGN 5.9). Hàm THUẦN: chỉ nhận dữ liệu và trả kết quả, không gọi Kotlin,
// nên chạy được unit test bằng `yarn test:ts` (file stats.test.ts).
// Không lưu streak hay best streak ở đâu cả (nguyên tắc 4): lần nào cần thì tính lại từ Sổ.

/** Phần của một dòng Sổ ngày mà phần thống kê cần dùng. */
export type DayLike = { date: string; targetMin: number; studiedSec: number };

/** Ngày đạt khi số giây đã học ≥ mục tiêu ngày × 60 (DESIGN 5.9). */
export function isMet(d: Pick<DayLike, 'targetMin' | 'studiedSec'>): boolean {
  return d.studiedSec >= d.targetMin * 60;
}

/** Cộng [n] ngày vào ngày dạng 'YYYY-MM-DD'. Tính theo lịch (UTC) nên không lệch vì múi giờ. */
export function addDays(date: string, n: number): string {
  const [y, m, d] = date.split('-').map(Number);
  return new Date(Date.UTC(y, m - 1, d + n)).toISOString().slice(0, 10);
}

/** 'YYYY-MM' của một ngày. */
export function monthOf(date: string): string {
  return date.slice(0, 7);
}

/**
 * Streak hiện tại: số ngày đạt liên tiếp, đếm ngược từ HÔM QUA. Hôm nay đã đạt thì cộng thêm 1.
 * Hôm nay chưa đạt thì chưa làm gãy streak (ngày chưa kết thúc). Thiếu dòng của một ngày nào đó
 * (trước khi cài app) thì dừng đếm.
 */
export function currentStreak(days: DayLike[], today: string): number {
  const byDate = new Map(days.map((d) => [d.date, d]));
  let n = 0;
  let date = addDays(today, -1);
  for (let row = byDate.get(date); row && isMet(row); row = byDate.get(date)) {
    n++;
    date = addDays(date, -1);
  }
  const t = byDate.get(today);
  return t && isMet(t) ? n + 1 : n;
}

/** Best streak: chuỗi ngày đạt liên tiếp dài nhất trong toàn bộ Sổ. Hai ngày không liền nhau thì là 2 chuỗi. */
export function bestStreak(days: DayLike[]): number {
  const sorted = [...days].sort((a, b) => (a.date < b.date ? -1 : a.date > b.date ? 1 : 0));
  let best = 0;
  let run = 0;
  let prev: string | null = null;
  for (const d of sorted) {
    if (!isMet(d)) {
      run = 0;
    } else {
      run = run > 0 && prev !== null && addDays(prev, 1) === d.date ? run + 1 : 1;
      best = Math.max(best, run);
    }
    prev = d.date;
  }
  return best;
}

/** Tổng số giây đã học trong tháng [month] ('YYYY-MM'). */
export function monthTotalSec(days: DayLike[], month: string): number {
  return days.reduce((sum, d) => (monthOf(d.date) === month ? sum + d.studiedSec : sum), 0);
}

/** [n] ngày liền nhau kết thúc ở [endDate] (cũ trước, mới sau), kèm dòng Sổ của từng ngày nếu có. */
export function lastDays<T extends DayLike>(days: T[], endDate: string, n: number): { date: string; row: T | null }[] {
  const byDate = new Map(days.map((d) => [d.date, d]));
  return Array.from({ length: n }, (_, i) => {
    const date = addDays(endDate, i - (n - 1));
    return { date, row: byDate.get(date) ?? null };
  });
}

/**
 * Lưới lịch của tháng [month] ('YYYY-MM'): các tuần, mỗi tuần 7 ô bắt đầu từ THỨ HAI.
 * Ô trống (thuộc tháng trước hoặc tháng sau) là null.
 */
export function monthGrid(month: string): (string | null)[][] {
  const [y, m] = month.split('-').map(Number);
  const daysInMonth = new Date(Date.UTC(y, m, 0)).getUTCDate();
  const lead = (new Date(Date.UTC(y, m - 1, 1)).getUTCDay() + 6) % 7; // Thứ Hai = 0 ... Chủ Nhật = 6
  const cells: (string | null)[] = Array(lead).fill(null);
  for (let d = 1; d <= daysInMonth; d++) cells.push(`${month}-${String(d).padStart(2, '0')}`);
  while (cells.length % 7 !== 0) cells.push(null);
  const weeks: (string | null)[][] = [];
  for (let i = 0; i < cells.length; i += 7) weeks.push(cells.slice(i, i + 7));
  return weeks;
}

/** Cộng [n] tháng vào 'YYYY-MM'. */
export function addMonths(month: string, n: number): string {
  const [y, m] = month.split('-').map(Number);
  return new Date(Date.UTC(y, m - 1 + n, 1)).toISOString().slice(0, 7);
}

/**
 * Loại của một ô trên lịch / một cột của biểu đồ:
 *  - met: ngày đạt;  missed: ngày đã qua mà không đạt;  today: hôm nay, chưa đạt;
 *  - none: không có dữ liệu (trước khi cài app);  future: ngày chưa tới.
 */
export type DayKind = 'met' | 'missed' | 'today' | 'none' | 'future';

export function dayKind(date: string, row: DayLike | null, today: string): DayKind {
  if (date > today) return 'future';
  if (!row) return 'none';
  if (isMet(row)) return 'met';
  return date === today ? 'today' : 'missed';
}
