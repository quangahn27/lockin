import { router } from 'expo-router';
import { Tabs } from 'expo-router/js-tabs';
import { useEffect } from 'react';
import type { ColorValue } from 'react-native';

import { TabIcon, type TabName } from '../../components/TabIcon';
import { hasCritical } from '../../lib/permissions';
import { useLockin } from '../../lib/store';
import { COLORS } from '../../lib/theme';

// Chỉ tự mở màn Hướng dẫn cấp quyền MỘT lần mỗi lần mở LockIn, để bấm "Để sau" thì không bị hỏi lại liên tục.
let onboardingShown = false;

// 4 tab chính (DESIGN 8). Màu của tab đang chọn đổi theo trạng thái trong ngày (xanh / cam / đỏ).
export default function TabsLayout() {
  const { accent, perm } = useLockin();

  // Thiếu quyền chính (đo thời gian, gác cổng) thì mở màn Hướng dẫn: lần đầu cài, hoặc sau khi cài lại.
  useEffect(() => {
    if (!perm || onboardingShown || hasCritical(perm)) return;
    onboardingShown = true;
    router.push('/onboarding');
  }, [perm]);

  return (
    <Tabs
      screenOptions={{
        headerShown: false,
        tabBarActiveTintColor: accent,
        tabBarInactiveTintColor: COLORS.dim,
        tabBarStyle: { backgroundColor: '#0A0A0A', borderTopColor: COLORS.border },
        tabBarLabelStyle: { fontSize: 12, fontWeight: '600' },
        sceneStyle: { backgroundColor: COLORS.bg },
      }}
    >
      <Tabs.Screen name="index" options={{ title: 'Hôm nay', tabBarIcon: tabIcon('today') }} />
      <Tabs.Screen name="rules" options={{ title: 'Quy tắc', tabBarIcon: tabIcon('rules') }} />
      <Tabs.Screen name="stats" options={{ title: 'Lịch sử', tabBarIcon: tabIcon('stats') }} />
      <Tabs.Screen name="settings" options={{ title: 'Cài đặt', tabBarIcon: tabIcon('settings') }} />
    </Tabs>
  );
}

/** Icon của một tab. Màu do thanh tab truyền vào (tab đang chọn có màu chủ đạo). */
function tabIcon(name: TabName) {
  return function TabBarIcon({ color }: { color: ColorValue }) {
    return <TabIcon name={name} color={color} />;
  };
}
