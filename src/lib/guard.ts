// Báo trước ở giao diện: lựa chọn nào là NỚI LUẬT và lúc này có bị chặn không (DESIGN 5.11, 5.12, bản 6).
// Hàm THUẦN, có test (guard.test.ts, chạy bằng `yarn test:ts`).
//
// Giao diện chỉ LÀM MỜ để báo trước. Nơi quyết định là Kotlin (lớp ChangePolicy): dù giao diện có sót chỗ nào,
// Kotlin vẫn từ chối và trả về câu báo lỗi.

import type { AppRule, AppType, Settings, Today } from './native';

/** Loại app trên tab Quy tắc: "Thường" là không có quy tắc nào. */
export type Kind = 'NORMAL' | AppType;

export type Guard = {
  /** true = đang chặn nới luật: chưa đủ mục tiêu hôm nay và không còn trong 10 phút hoàn tác. */
  locked: boolean;
  /** Số phút còn thiếu, làm tròn lên (giống màn khóa). */
  missingMin: number;
  /** Lần siết luật vừa làm còn được hoàn tác đến lúc này (mili giây), null = không. */
  undoUntilMs: number | null;
};

type TodayLike = Pick<Today, 'met' | 'targetMin' | 'studiedSec' | 'undoUntilMs'>;

/**
 * Trạng thái chặn nới luật lúc [nowMs]. Trong 10 phút hoàn tác thì không làm mờ gì: giao diện không biết trạng
 * thái trước lần siết, nên để Kotlin quyết định (đổi về như cũ thì được, lỏng hơn thì bị từ chối kèm lý do).
 */
export function guardOf(today: TodayLike | null, nowMs: number): Guard {
  if (!today) return { locked: false, missingMin: 0, undoUntilMs: null };
  const undoUntilMs = today.undoUntilMs != null && today.undoUntilMs > nowMs ? today.undoUntilMs : null;
  const missingMin = Math.max(0, Math.ceil((today.targetMin * 60 - today.studiedSec) / 60));
  return { locked: !today.met && undoUntilMs == null, missingMin, undoUntilMs };
}

/** Đổi một app từ loại [from] sang các loại này là nới luật. */
export function looserKinds(from: Kind): Kind[] {
  // Giới hạn → Thường hoặc Bắt buộc: bỏ khóa.
  // Thường → Bắt buộc: thêm app học (đặt TikTok là Bắt buộc thì xem TikTok vẫn tính là học).
  // Bắt buộc → Thường/Giới hạn: bớt app học, không dễ hơn chút nào.
  if (from === 'RESTRICTED') return ['NORMAL', 'MANDATORY'];
  if (from === 'NORMAL') return ['MANDATORY'];
  return [];
}

/** Đổi hạn mức từ [from] sang [to] (null = không giới hạn) có phải nới luật không: tăng, hoặc bỏ hạn mức. */
export function isLooserLimit(from: number | null, to: number | null): boolean {
  return from != null && (to == null || to > from);
}

/** Lưu [patch] lên cài đặt [old] có nới luật chỗ nào không (giống phần cài đặt của ChangePolicy bên Kotlin). */
export function settingsLoosen(old: Settings, patch: Partial<Settings>): boolean {
  const n = { ...old, ...patch };
  return (
    n.baseTargetMin < old.baseTargetMin ||
    (old.debtMode && !n.debtMode) ||
    n.emergencyPerDay > old.emergencyPerDay ||
    n.emergencyMinutes > old.emergencyMinutes ||
    // Đổi câu cam kết theo hướng nào cũng tính: đổi thành "a" là mở khẩn cấp quá dễ.
    n.commitmentText !== old.commitmentText ||
    // "HH:MM" so sánh chuỗi cũng là so sánh giờ ("08:30" < "09:00"). Muộn hơn = thêm giờ tự do.
    n.lockStartTime > old.lockStartTime
  );
}

/**
 * Nhập file sao lưu có bị chặn không: nhập thay TOÀN BỘ quy tắc, nên chưa đủ mục tiêu thì chỉ nhập được khi
 * chưa có app Giới hạn nào (vừa cài lại app). Không có ngoại lệ 10 phút hoàn tác ở đây (giống Kotlin).
 */
export function importBlocked(today: Pick<Today, 'met'> | null, rules: Pick<AppRule, 'type'>[]): boolean {
  return today != null && !today.met && rules.some((r) => r.type === 'RESTRICTED');
}

/** Câu báo khi chạm vào lựa chọn bị làm mờ. */
export function lockedText(missingMin: number): string {
  return `Học đủ ${missingMin} phút nữa mới đổi được. Chưa đủ mục tiêu thì chỉ siết luật được.`;
}

/** Lúc [nowMin] (số phút từ 00:00) còn trước giờ bắt đầu khóa [lockStartTime] không (DESIGN 5.11). */
export function beforeLockStart(lockStartTime: string, nowMin: number): boolean {
  const [h, m] = lockStartTime.split(':').map(Number);
  return nowMin < h * 60 + m;
}
