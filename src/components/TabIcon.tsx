// Icon của 4 tab, vẽ bằng react-native-svg (không cần thêm thư viện icon).

import type { ColorValue } from 'react-native';
import Svg, { Circle, Line, Path, Rect } from 'react-native-svg';

export type TabName = 'today' | 'rules' | 'stats' | 'settings';

export function TabIcon({ name, color, size = 24 }: { name: TabName; color: ColorValue; size?: number }) {
  const common = { stroke: color, strokeWidth: 2, fill: 'none', strokeLinecap: 'round' as const, strokeLinejoin: 'round' as const };
  return (
    <Svg width={size} height={size} viewBox="0 0 24 24">
      {name === 'today' && (
        <>
          {/* Vòng tiến độ */}
          <Circle cx={12} cy={12} r={9} {...common} opacity={0.35} />
          <Path d="M12 3 A9 9 0 1 1 3.5 15" {...common} />
        </>
      )}
      {name === 'rules' && (
        <>
          {/* Ổ khóa */}
          <Rect x={5} y={11} width={14} height={10} rx={2} {...common} />
          <Path d="M8 11 V8 a4 4 0 0 1 8 0 V11" {...common} />
        </>
      )}
      {name === 'stats' && (
        <>
          {/* Biểu đồ cột */}
          <Line x1={6} y1={20} x2={6} y2={13} {...common} />
          <Line x1={12} y1={20} x2={12} y2={5} {...common} />
          <Line x1={18} y1={20} x2={18} y2={10} {...common} />
        </>
      )}
      {name === 'settings' && (
        <>
          {/* Thanh trượt cài đặt */}
          <Line x1={4} y1={7} x2={20} y2={7} {...common} />
          <Line x1={4} y1={17} x2={20} y2={17} {...common} />
          <Circle cx={9} cy={7} r={2.5} {...common} fill="#000000" />
          <Circle cx={15} cy={17} r={2.5} {...common} fill="#000000" />
        </>
      )}
    </Svg>
  );
}
