// Lớp bọc module Kotlin: màn hình chỉ import từ đây, không import thẳng từ modules/.
export { default as LockinCore } from '../../modules/lockin-core';
export type {
  AppRule,
  AppType,
  BuildInfo,
  DayLog,
  EmergencyGrant,
  GatekeeperLogEntry,
  GatekeeperStatus,
  InstalledApp,
  PermissionStatus,
  Settings,
  SettingsKind,
  Today,
} from '../../modules/lockin-core';
