import { Stack } from 'expo-router';
import { StatusBar } from 'expo-status-bar';

// Bố cục gốc của app. Phase 0 chỉ có một màn hình; 4 tab sẽ được thêm ở Phase 6.
export default function RootLayout() {
  return (
    <>
      <StatusBar style="light" />
      <Stack
        screenOptions={{
          headerShown: false,
          contentStyle: { backgroundColor: '#000000' },
        }}
      />
    </>
  );
}
