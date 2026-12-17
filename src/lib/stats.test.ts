// Unit test cho stats.ts (DESIGN 5.9). Chạy: yarn test:ts
import assert from 'node:assert/strict';
import { test } from 'node:test';

import {
  addDays,
  addMonths,
  bestStreak,
  currentStreak,
  dayKind,
  isMet,
  lastDays,
  monthGrid,
  monthTotalSec,
  type DayLike,
} from './stats.ts';

/** Tạo Sổ thử: mỗi ký tự là một ngày liên tiếp bắt đầu từ [start]. 'x' = đạt, '.' = không đạt. */
function ledger(start: string, pattern: string, target = 20): DayLike[] {
  return [...pattern].map((c, i) => ({
    date: addDays(start, i),
    targetMin: target,
    studiedSec: c === 'x' ? target * 60 : target * 60 - 1,
  }));
}

test('ngày đạt khi số giây ≥ mục tiêu × 60', () => {
  assert.equal(isMet({ targetMin: 20, studiedSec: 1200 }), true);
  assert.equal(isMet({ targetMin: 20, studiedSec: 1199 }), false);
});

test('cộng ngày qua tháng, qua năm, năm nhuận', () => {
  assert.equal(addDays('2026-12-31', 1), '2027-01-01');
  assert.equal(addDays('2026-03-01', -1), '2026-02-28');
  assert.equal(addDays('2028-02-28', 1), '2028-02-29');
});

test('streak: đếm ngược từ hôm qua, hôm nay chưa đạt thì chưa gãy', () => {
  // 11..18/12: . x x x . x x .  → hôm qua (17) đạt, 16 đạt, 15 không → streak 2; hôm nay (18) chưa đạt.
  const days = ledger('2026-12-11', '.xxx.xx.');
  assert.equal(currentStreak(days, '2026-12-18'), 2);
});

test('streak: hôm nay đã đạt thì cộng thêm 1', () => {
  const days = ledger('2026-12-14', 'xxxx'); // 14..17, hôm nay 17 đạt
  assert.equal(currentStreak(days, '2026-12-17'), 4);
});

test('streak: hôm qua không đạt thì streak chỉ còn hôm nay', () => {
  assert.equal(currentStreak(ledger('2026-12-15', 'x.x'), '2026-12-17'), 1);
  assert.equal(currentStreak(ledger('2026-12-15', 'x..'), '2026-12-17'), 0);
});

test('streak: Sổ mới (chỉ có hôm nay) và Sổ trống', () => {
  assert.equal(currentStreak(ledger('2026-12-17', 'x'), '2026-12-17'), 1);
  assert.equal(currentStreak([], '2026-12-17'), 0);
});

test('best streak: chuỗi dài nhất, kể cả khi đã gãy', () => {
  assert.equal(bestStreak(ledger('2026-12-01', 'xx.xxxx.xx')), 4);
  assert.equal(bestStreak(ledger('2026-12-01', '....')), 0);
  assert.equal(bestStreak([]), 0);
});

test('best streak: hai ngày đạt không liền nhau (thiếu dòng) không nối thành một chuỗi', () => {
  const days = [...ledger('2026-12-01', 'xx'), ...ledger('2026-12-05', 'xxx')];
  assert.equal(bestStreak(days), 3);
});

test('best streak không phụ thuộc thứ tự dòng', () => {
  const days = ledger('2026-12-01', 'x.xxx').reverse();
  assert.equal(bestStreak(days), 3);
});

test('best streak tính cả mục tiêu khác nhau từng ngày (có nợ)', () => {
  const days: DayLike[] = [
    { date: '2026-12-15', targetMin: 20, studiedSec: 600 }, // thiếu 10 phút
    { date: '2026-12-16', targetMin: 30, studiedSec: 1800 }, // đạt (gồm nợ)
    { date: '2026-12-17', targetMin: 20, studiedSec: 1500 }, // đạt
  ];
  assert.equal(bestStreak(days), 2);
  assert.equal(currentStreak(days, '2026-12-17'), 2);
});

test('tổng tháng chỉ cộng các ngày trong tháng đó', () => {
  const days: DayLike[] = [
    { date: '2026-11-30', targetMin: 20, studiedSec: 999 },
    { date: '2026-12-01', targetMin: 20, studiedSec: 600 },
    { date: '2026-12-31', targetMin: 20, studiedSec: 60 },
    { date: '2027-01-01', targetMin: 20, studiedSec: 999 },
  ];
  assert.equal(monthTotalSec(days, '2026-12'), 660);
  assert.equal(monthTotalSec(days, '2026-10'), 0);
});

test('7 ngày gần nhất: đủ 7 ô, ngày thiếu dữ liệu là null', () => {
  const days = ledger('2026-12-15', 'xx.');
  const out = lastDays(days, '2026-12-17', 7);
  assert.deepEqual(
    out.map((d) => d.date),
    ['2026-12-11', '2026-12-12', '2026-12-13', '2026-12-14', '2026-12-15', '2026-12-16', '2026-12-17'],
  );
  assert.equal(out[0].row, null);
  assert.equal(out[6].row?.date, '2026-12-17');
});

test('lưới lịch tháng 12/2026: bắt đầu từ Thứ Ba (ô Thứ Hai trống)', () => {
  const weeks = monthGrid('2026-12');
  assert.equal(weeks.length, 5);
  assert.deepEqual(weeks[0], [null, '2026-12-01', '2026-12-02', '2026-12-03', '2026-12-04', '2026-12-05', '2026-12-06']);
  assert.deepEqual(weeks[4], ['2026-12-28', '2026-12-29', '2026-12-30', '2026-12-31', null, null, null]);
  assert.ok(weeks.every((w) => w.length === 7));
});

test('lưới lịch tháng bắt đầu đúng Thứ Hai và tháng Hai năm nhuận', () => {
  assert.equal(monthGrid('2027-02')[0][0], '2027-02-01'); // 01/02/2027 là Thứ Hai
  const feb2028 = monthGrid('2028-02').flat().filter(Boolean);
  assert.equal(feb2028.length, 29);
});

test('cộng tháng qua năm', () => {
  assert.equal(addMonths('2026-12', 1), '2027-01');
  assert.equal(addMonths('2027-01', -1), '2026-12');
});

test('loại ô lịch', () => {
  const today = '2026-12-17';
  assert.equal(dayKind('2026-12-18', null, today), 'future');
  assert.equal(dayKind('2026-12-10', null, today), 'none');
  assert.equal(dayKind('2026-12-16', { date: '2026-12-16', targetMin: 20, studiedSec: 1200 }, today), 'met');
  assert.equal(dayKind('2026-12-16', { date: '2026-12-16', targetMin: 20, studiedSec: 10 }, today), 'missed');
  assert.equal(dayKind(today, { date: today, targetMin: 20, studiedSec: 10 }, today), 'today');
  assert.equal(dayKind(today, { date: today, targetMin: 20, studiedSec: 1200 }, today), 'met');
});
