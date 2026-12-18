// Unit test cho guard.ts: giao diện báo trước lựa chọn nới luật (DESIGN 5.11, 5.12). Chạy: yarn test:ts
import assert from 'node:assert/strict';
import { test } from 'node:test';

import { beforeLockStart, guardOf, importBlocked, isLooserLimit, looserKinds, settingsLoosen } from './guard.ts';
import type { Settings } from './native';

const NOW = 1_000_000;
const today = (studiedSec: number, undoUntilMs: number | null = null) => ({
  met: studiedSec >= 20 * 60,
  targetMin: 20,
  studiedSec,
  undoUntilMs,
});

const SETTINGS: Settings = {
  baseTargetMin: 20,
  debtMode: true,
  reminderTimes: ['20:00'],
  emergencyPerDay: 2,
  emergencyMinutes: 5,
  commitmentText: 'Tôi học xong rồi mới giải trí.',
  primaryStudyApp: null,
  lockStartTime: '09:00',
};

test('chưa đủ mục tiêu thì chặn nới luật, ghi số phút còn thiếu (làm tròn lên)', () => {
  assert.deepEqual(guardOf(today(8 * 60 + 30), NOW), { locked: true, missingMin: 12, undoUntilMs: null });
});

test('đủ mục tiêu thì không chặn', () => {
  assert.equal(guardOf(today(20 * 60), NOW).locked, false);
});

test('trong 10 phút hoàn tác thì không làm mờ, để Kotlin quyết định', () => {
  assert.deepEqual(guardOf(today(0, NOW + 60_000), NOW), { locked: false, missingMin: 20, undoUntilMs: NOW + 60_000 });
  // Hết hạn hoàn tác thì chặn lại như thường.
  assert.deepEqual(guardOf(today(0, NOW - 1), NOW), { locked: true, missingMin: 20, undoUntilMs: null });
});

test('chưa đọc được Sổ thì không làm mờ gì', () => {
  assert.equal(guardOf(null, NOW).locked, false);
});

test('đổi loại app: Giới hạn → Thường/Bắt buộc và Thường → Bắt buộc là nới luật', () => {
  assert.deepEqual(looserKinds('RESTRICTED'), ['NORMAL', 'MANDATORY']);
  assert.deepEqual(looserKinds('NORMAL'), ['MANDATORY']);
  assert.deepEqual(looserKinds('MANDATORY'), []);
});

test('hạn mức: tăng hoặc bỏ là nới luật; giảm hoặc đặt mới thì không', () => {
  assert.equal(isLooserLimit(30, 60), true);
  assert.equal(isLooserLimit(30, null), true);
  assert.equal(isLooserLimit(30, 15), false);
  assert.equal(isLooserLimit(null, 30), false);
  assert.equal(isLooserLimit(30, 30), false);
});

test('cài đặt: các thay đổi nới luật', () => {
  assert.equal(settingsLoosen(SETTINGS, { baseTargetMin: 10 }), true);
  assert.equal(settingsLoosen(SETTINGS, { debtMode: false }), true);
  assert.equal(settingsLoosen(SETTINGS, { emergencyPerDay: 3 }), true);
  assert.equal(settingsLoosen(SETTINGS, { emergencyMinutes: 10 }), true);
  assert.equal(settingsLoosen(SETTINGS, { commitmentText: 'a' }), true);
  assert.equal(settingsLoosen(SETTINGS, { lockStartTime: '10:00' }), true);
});

test('cài đặt: siết luật và thay đổi trung tính thì không', () => {
  assert.equal(settingsLoosen(SETTINGS, { baseTargetMin: 30 }), false);
  assert.equal(settingsLoosen(SETTINGS, { emergencyPerDay: 1 }), false);
  assert.equal(settingsLoosen(SETTINGS, { lockStartTime: '08:00' }), false);
  assert.equal(settingsLoosen(SETTINGS, { lockStartTime: '00:00' }), false);
  assert.equal(settingsLoosen(SETTINGS, { reminderTimes: [], primaryStudyApp: 'com.openquiz' }), false);
  assert.equal(settingsLoosen({ ...SETTINGS, debtMode: false }, { debtMode: true }), false);
});

test('nhập sao lưu bị chặn khi chưa đủ mục tiêu và đã có app Giới hạn', () => {
  assert.equal(importBlocked({ met: false }, [{ type: 'RESTRICTED' }]), true);
  assert.equal(importBlocked({ met: false }, [{ type: 'MANDATORY' }]), false); // vừa cài lại app
  assert.equal(importBlocked({ met: true }, [{ type: 'RESTRICTED' }]), false);
});

test('giờ bắt đầu khóa: trước giờ đó là giờ tự do', () => {
  assert.equal(beforeLockStart('09:00', 8 * 60 + 59), true);
  assert.equal(beforeLockStart('09:00', 9 * 60), false);
  assert.equal(beforeLockStart('09:00', 30), true); // thức khuya 00:30 cũng là giờ tự do
  assert.equal(beforeLockStart('00:00', 0), false); // "00:00" = không có giờ tự do
});
