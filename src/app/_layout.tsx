import { Stack } from 'expo-router';
import { StatusBar } from 'expo-status-bar';

import { LockinProvider } from '../lib/store';
import { COLORS } from '../lib/theme';

// Bố cục gốc: kho dữ liệu dùng chung (LockinProvider) bọc mọi màn hình.
// (tabs) = 4 tab chính. Các màn mở ĐÈ lên tab: thử thách khẩn cấp, nhật ký gác cổng, hướng dẫn cấp quyền.
export default function RootLayout() {
  return (
    <LockinProvider>
      <StatusBar style="light" />
      <Stack
        screenOptions={{
          headerShown: false,
          contentStyle: { backgroundColor: COLORS.bg },
        }}
      >
        <Stack.Screen name="(tabs)" />
        <Stack.Screen name="emergency" />
        <Stack.Screen name="gatekeeper-log" />
        <Stack.Screen name="onboarding" />
      </Stack>
    </LockinProvider>
  );
}
