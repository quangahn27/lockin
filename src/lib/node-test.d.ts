// Khai báo kiểu tối thiểu cho bộ chạy test có sẵn của Node (node:test, node:assert), để `yarn typecheck`
// kiểm tra được các file *.test.ts mà không phải cài thêm thư viện @types/node.
declare module 'node:test' {
  export function test(name: string, fn: () => void | Promise<void>): void;
}

declare module 'node:assert/strict' {
  const assert: {
    equal(actual: unknown, expected: unknown, message?: string): void;
    deepEqual(actual: unknown, expected: unknown, message?: string): void;
    ok(value: unknown, message?: string): void;
  };
  export default assert;
}
