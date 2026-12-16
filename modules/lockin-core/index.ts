// Re-export the native module. On web, it will be resolved to LockinCoreModule.web.ts
// and on native platforms to LockinCoreModule.ts
export { default } from './src/LockinCoreModule';
export * from './src/LockinCore.types';
