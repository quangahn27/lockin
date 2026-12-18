import { useEffect, useMemo, useState } from 'react';
import { FlatList, Image, KeyboardAvoidingView, StyleSheet, Switch, Text, TextInput, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { GuardNote } from '../../components/GuardNote';
import { Button, Card, Hint, Segment, ui } from '../../components/ui';
import { errorText } from '../../lib/format';
import { isLooserLimit, looserKinds, type Guard, type Kind } from '../../lib/guard';
import { LockinCore, type AppRule, type InstalledApp } from '../../lib/native';
import { useLockin } from '../../lib/store';
import { COLORS } from '../../lib/theme';

// TAB 2 – QUY TẮC APP (DESIGN 8): mục tiêu gốc ở đầu màn hình, ô tìm app, danh sách app đã cài.
// Mỗi app là Thường / Bắt buộc / Bị giới hạn. Mọi thay đổi LƯU NGAY và hiện "Đã lưu ✓ ..." ở cuối màn hình
// (ghi nhận ở mốc A: trước đây không có dấu hiệu đã lưu nên tưởng chưa lưu).
// Bản 6 (DESIGN 5.12): chưa đủ mục tiêu thì các lựa chọn NỚI LUẬT bị làm mờ, chạm vào thì báo lý do.

const KIND_TEXT: Record<Kind, string> = { NORMAL: 'Thường', MANDATORY: 'Bắt buộc', RESTRICTED: 'Giới hạn' };
const KIND_OPTIONS = (['NORMAL', 'MANDATORY', 'RESTRICTED'] as Kind[]).map((k) => ({ value: k, text: KIND_TEXT[k] }));

export default function RulesScreen() {
  const { rules, settings, saveRules, accent, showToast, guard, warnLocked } = useLockin();
  const [apps, setApps] = useState<InstalledApp[] | null>(null);
  const [query, setQuery] = useState('');

  useEffect(() => {
    LockinCore.getInstalledApps()
      .then(setApps)
      .catch((e) => showToast(errorText(e), 'error'));
  }, [showToast]);

  const ruleOf = useMemo(() => new Map(rules.map((r) => [r.packageName, r])), [rules]);

  // App đã có quy tắc lên đầu (Bắt buộc trước, Giới hạn sau), rồi tới các app còn lại.
  const shown = useMemo(() => {
    const q = query.trim().toLowerCase();
    const rank = (a: InstalledApp) => {
      const t = ruleOf.get(a.packageName)?.type;
      return t === 'MANDATORY' ? 0 : t === 'RESTRICTED' ? 1 : 2;
    };
    return (apps ?? [])
      .filter((a) => !q || a.label.toLowerCase().includes(q) || a.packageName.toLowerCase().includes(q))
      .sort((a, b) => rank(a) - rank(b));
  }, [apps, query, ruleOf]);

  const setKind = (app: InstalledApp, kind: Kind) => {
    const others = rules.filter((r) => r.packageName !== app.packageName);
    const saved = `Đã lưu ✓ ${app.label}: ${KIND_TEXT[kind]}`;
    if (kind === 'NORMAL') return saveRules(others, saved);
    const old = ruleOf.get(app.packageName);
    saveRules(
      [
        ...others,
        {
          packageName: app.packageName,
          label: app.label,
          type: kind,
          lockUntilKpi: old?.lockUntilKpi ?? true,
          dailyLimitMin: kind === 'RESTRICTED' ? (old?.dailyLimitMin ?? null) : null,
        },
      ],
      saved,
    );
  };

  const patchRule = (rule: AppRule, patch: Partial<AppRule>, saved: string) =>
    saveRules(
      rules.map((r) => (r.packageName === rule.packageName ? { ...r, ...patch } : r)),
      `Đã lưu ✓ ${rule.label}: ${saved}`,
    );

  const mandatoryCount = rules.filter((r) => r.type === 'MANDATORY').length;
  const restrictedCount = rules.filter((r) => r.type === 'RESTRICTED').length;

  const header = (
    <View>
      <Text style={styles.title}>Quy tắc app</Text>
      <GuardNote guard={guard} />
      <BaseTargetCard key={settings?.baseTargetMin ?? 0} accent={accent} />
      <TextInput
        style={ui.input}
        placeholder="Tìm app…"
        placeholderTextColor={COLORS.dim}
        value={query}
        onChangeText={setQuery}
        autoCorrect={false}
        accessibilityLabel="Tìm app"
      />
      <Text style={[ui.muted, styles.count]}>
        {apps ? `${shown.length} app · ${mandatoryCount} app học · ${restrictedCount} app bị giới hạn` : 'Đang tải danh sách app…'}
      </Text>
    </View>
  );

  return (
    <SafeAreaView style={styles.screen} edges={['top']}>
      <KeyboardAvoidingView style={styles.flex} behavior="padding">
        <FlatList
          data={shown}
          keyExtractor={(a) => a.packageName}
          ListHeaderComponent={header}
          keyboardShouldPersistTaps="handled"
          contentContainerStyle={styles.content}
          // Vẽ lại các dòng khi trạng thái chặn nới luật đổi (học đủ, hết 10 phút hoàn tác).
          extraData={`${guard.locked}:${guard.missingMin}`}
          renderItem={({ item }) => {
            const rule = ruleOf.get(item.packageName);
            return (
              <AppRow
                // key theo hạn mức đã lưu: lưu xong thì ô nhập hiện lại đúng giá trị trong Sổ.
                key={`${item.packageName}:${rule?.dailyLimitMin ?? ''}`}
                app={item}
                rule={rule}
                accent={accent}
                guard={guard}
                onLocked={warnLocked}
                onKind={(k) => setKind(item, k)}
                onPatch={(p, saved) => rule && patchRule(rule, p, saved)}
              />
            );
          }}
        />
      </KeyboardAvoidingView>
    </SafeAreaView>
  );
}

/** Mục tiêu gốc: số phút phải học mỗi ngày (chưa tính nợ). Đổi thì áp dụng ngay hôm nay, nợ giữ nguyên. */
function BaseTargetCard({ accent }: { accent: string }) {
  const { settings, saveSettings, guard, warnLocked } = useLockin();
  const saved = settings?.baseTargetMin;
  // Ô nhập bắt đầu bằng giá trị đã lưu. Lưu xong, thẻ được dựng lại (key ở trên) nên hiện đúng giá trị mới.
  const [draft, setDraft] = useState(saved ? String(saved) : '');

  const n = Number(draft);
  const valid = draft.trim() !== '' && Number.isInteger(n) && n >= 1 && n <= 1440;
  const dirty = valid && n !== saved;
  // Hạ mục tiêu là nới luật: chưa đủ mục tiêu thì làm mờ nút Lưu (nâng lên thì lúc nào cũng được).
  const blocked = dirty && guard.locked && saved != null && n < saved;

  return (
    <Card title="Mục tiêu gốc">
      <View style={ui.row}>
        <TextInput
          style={[ui.input, ui.flex]}
          keyboardType="number-pad"
          value={draft}
          onChangeText={setDraft}
          maxLength={4}
          accessibilityLabel="Mục tiêu gốc, số phút mỗi ngày"
        />
        <Text style={ui.muted}>phút/ngày</Text>
        <Button
          text="Lưu"
          small
          color={accent}
          disabled={!dirty}
          dimmed={blocked}
          onPress={() =>
            blocked
              ? warnLocked()
              : saveSettings({ baseTargetMin: n }, `Đã lưu ✓ Mục tiêu gốc ${n} phút (áp dụng ngay hôm nay)`)
          }
          accessibilityLabel="Lưu mục tiêu gốc"
        />
      </View>
      <Hint color={!valid ? COLORS.red : dirty ? COLORS.orange : undefined}>
        {!valid
          ? 'Nhập số nguyên từ 1 đến 1440.'
          : blocked
            ? `Hạ mục tiêu là nới luật: học đủ ${guard.missingMin} phút nữa mới hạ được.`
            : dirty
              ? 'Chưa lưu.'
              : 'Đã lưu ✓ · Đổi thì áp dụng ngay cho hôm nay, phần nợ giữ nguyên.'}
      </Hint>
    </Card>
  );
}

function AppRow(props: {
  app: InstalledApp;
  rule: AppRule | undefined;
  accent: string;
  guard: Guard;
  /** Chạm vào lựa chọn bị làm mờ (nới luật khi chưa đủ mục tiêu): báo lý do. */
  onLocked: () => void;
  onKind: (k: Kind) => void;
  onPatch: (p: Partial<AppRule>, saved: string) => void;
}) {
  const { app, rule } = props;
  const locked = props.guard.locked;
  const kind: Kind = rule?.type ?? 'NORMAL';
  const [limitDraft, setLimitDraft] = useState(rule?.dailyLimitMin ? String(rule.dailyLimitMin) : '');
  const n = Number(limitDraft);
  const limitValid = limitDraft.trim() === '' || (Number.isInteger(n) && n >= 1 && n <= 1440);
  const newLimit = limitDraft.trim() === '' ? null : n;
  const limitDirty = limitValid && newLimit !== (rule?.dailyLimitMin ?? null);
  // Tăng hoặc bỏ hạn mức là nới luật; giảm hoặc đặt hạn mức mới thì lúc nào cũng được.
  const limitBlocked = limitDirty && locked && isLooserLimit(rule?.dailyLimitMin ?? null, newLimit);
  // Tắt "khóa đến khi đủ mục tiêu" là nới luật; bật lên thì được.
  const kpiBlocked = locked && !!rule?.lockUntilKpi;

  return (
    <View style={[styles.appRow, kind !== 'NORMAL' && { borderColor: kind === 'MANDATORY' ? COLORS.green : COLORS.orange }]}>
      <View style={ui.row}>
        <Image source={{ uri: app.iconPath }} style={styles.icon} />
        <View style={ui.flex}>
          <Text style={styles.appLabel} numberOfLines={1}>
            {app.label}
          </Text>
          <Text style={styles.appPkg} numberOfLines={1}>
            {app.packageName}
          </Text>
        </View>
      </View>

      <Segment
        options={KIND_OPTIONS}
        value={kind}
        onChange={props.onKind}
        color={props.accent}
        label={app.label}
        dimmed={locked ? looserKinds(kind) : undefined}
        onDimmedPress={props.onLocked}
      />

      {rule?.type === 'RESTRICTED' && (
        <View style={styles.restrictBox}>
          <View style={ui.row}>
            <Text style={[ui.label, ui.flex]}>Khóa đến khi đủ mục tiêu ngày</Text>
            <Switch
              value={rule.lockUntilKpi}
              // Bị chặn thì không lưu: công tắc tự bật lại vì giá trị vẫn lấy từ Sổ.
              onValueChange={(v) =>
                !v && kpiBlocked
                  ? props.onLocked()
                  : props.onPatch({ lockUntilKpi: v }, `khóa đến khi đủ mục tiêu: ${v ? 'BẬT' : 'TẮT'}`)
              }
              style={kpiBlocked ? styles.dim : undefined}
              trackColor={{ true: props.accent, false: '#333' }}
              thumbColor="#FFFFFF"
              accessibilityLabel={`Khóa ${app.label} đến khi đủ mục tiêu`}
            />
          </View>
          <View style={[ui.row, styles.limitRow]}>
            <Text style={[ui.label, ui.flex]}>Hạn mức mỗi ngày (phút)</Text>
            <TextInput
              style={[ui.input, styles.limitInput]}
              keyboardType="number-pad"
              value={limitDraft}
              onChangeText={setLimitDraft}
              placeholder="không"
              placeholderTextColor={COLORS.dim}
              maxLength={4}
              accessibilityLabel={`Hạn mức ${app.label}`}
            />
            <Button
              text="Lưu"
              small
              color={props.accent}
              disabled={!limitDirty}
              dimmed={limitBlocked}
              onPress={() =>
                limitBlocked
                  ? props.onLocked()
                  : props.onPatch({ dailyLimitMin: newLimit }, newLimit ? `hạn mức ${newLimit} phút/ngày` : 'bỏ hạn mức')
              }
              accessibilityLabel={`Lưu hạn mức ${app.label}`}
            />
          </View>
          <Hint color={!limitValid ? COLORS.red : limitDirty ? COLORS.orange : undefined}>
            {!limitValid
              ? 'Nhập số nguyên từ 1 đến 1440, hoặc để trống (không giới hạn).'
              : limitBlocked
                ? `Tăng hoặc bỏ hạn mức là nới luật: học đủ ${props.guard.missingMin} phút nữa mới lưu được.`
                : limitDirty
                ? 'Hạn mức chưa lưu: bấm Lưu.'
                : 'Loại app và công tắc lưu ngay khi chạm.'}
          </Hint>
        </View>
      )}
      {rule?.type === 'MANDATORY' && <Hint color={COLORS.green}>Thời gian dùng app này được tính là thời gian học.</Hint>}
    </View>
  );
}

const styles = StyleSheet.create({
  screen: { flex: 1, backgroundColor: COLORS.bg },
  flex: { flex: 1 },
  content: { padding: 16, paddingBottom: 40 },
  title: { color: COLORS.text, fontSize: 30, fontWeight: '800', marginBottom: 14 },
  count: { marginTop: 8, marginBottom: 8 },
  appRow: {
    backgroundColor: COLORS.card,
    borderRadius: 14,
    padding: 12,
    marginBottom: 10,
    borderWidth: 1,
    borderColor: 'transparent',
  },
  icon: { width: 40, height: 40, borderRadius: 10 },
  appLabel: { color: COLORS.text, fontSize: 16, fontWeight: '600' },
  appPkg: { color: COLORS.dim, fontSize: 12 },
  restrictBox: { marginTop: 10, paddingTop: 10, borderTopWidth: 1, borderTopColor: COLORS.border },
  limitRow: { marginTop: 8 },
  limitInput: { width: 80, textAlign: 'center' },
  dim: { opacity: 0.35 },
});
