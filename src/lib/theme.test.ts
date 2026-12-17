// Unit test cho theme.ts: màu theo trạng thái (DESIGN 8). Chạy: yarn test:ts
import assert from 'node:assert/strict';
import { test } from 'node:test';

import { accentOf, COLORS, dayStatus, minutesOf } from './theme.ts';

const at = (hhmm: string) => minutesOf(hhmm);
const reminders = ['20:00', '21:30', '22:30'];

test('đã đủ mục tiêu thì luôn xanh lá, kể cả lúc khuya', () => {
  assert.equal(dayStatus(true, reminders, at('23:59')), 'met');
  assert.equal(accentOf('met'), COLORS.green);
});

test('chưa đủ, chưa qua mốc nhắc cuối: cam', () => {
  assert.equal(dayStatus(false, reminders, at('08:00')), 'behind');
  assert.equal(dayStatus(false, reminders, at('22:29')), 'behind');
  assert.equal(accentOf('behind'), COLORS.orange);
});

test('chưa đủ, từ đúng mốc nhắc cuối trở đi: đỏ', () => {
  assert.equal(dayStatus(false, reminders, at('22:30')), 'late');
  assert.equal(dayStatus(false, reminders, at('23:10')), 'late');
  assert.equal(accentOf('late'), COLORS.red);
});

test('mốc nhắc không theo thứ tự vẫn lấy mốc muộn nhất', () => {
  assert.equal(dayStatus(false, ['22:30', '07:00'], at('21:00')), 'behind');
});

test('không có giờ nhắc nào: đỏ từ 22:00', () => {
  assert.equal(dayStatus(false, [], at('21:59')), 'behind');
  assert.equal(dayStatus(false, [], at('22:00')), 'late');
});
