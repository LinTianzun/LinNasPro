#!/usr/bin/env node
/**
 * gen-tokens.mjs —— 从 design/tokens.json 生成三端设计令牌产物(C2)。
 *
 * 用法: node scripts/gen-tokens.mjs
 *
 * 生成(勿手改产物):
 *   1) android/app/src/main/res/values/colors.xml         —— t_<theme>_* + 语义别名 + sw_* + ic_* + scrim_*
 *   2) web/src/styles/tokens.css                          —— :root 静态 token + [data-theme] 色板 + [data-ui-size]
 *   3) android/.../compose/LinNasComposeTheme.kt          —— themes 显式映射表(补齐到 10 主题)
 *
 * 单一来源是 design/tokens.json。CI 会跑本脚本后 `git diff --exit-code`,
 * 任一产物与仓库版本不同即失败(见 .github/workflows/ci.yml 的 design-tokens job)。
 */
import { readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { dirname, join } from 'node:path';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const tokens = JSON.parse(readFileSync(join(root, 'design', 'tokens.json'), 'utf8'));

const SEM = tokens.semanticFields; // [ink,surface,surfaceHigh,outline,text,textDim,primary,onPrimary,danger,success]
const themes = tokens.themes;

// ---- 1) Android colors.xml -------------------------------------------------
function kebab(s) { return s.replace(/[A-Z]/g, (c) => '_' + c.toLowerCase()); }
// 过滤掉 JSON 里的 $comment 说明键,只留真正的颜色条目。
function colorEntries(obj) { return Object.entries(obj).filter(([k]) => !k.startsWith('$')); }
function genColorsXml() {
  const L = [];
  const blue = themes.find((t) => t.key === 'blue');
  L.push('<?xml version="1.0" encoding="utf-8"?>');
  L.push('<resources>');
  L.push('    <!-- 本文件由 scripts/gen-tokens.mjs 从 design/tokens.json 生成,勿手改。 -->');
  L.push('');
  L.push('    <!-- 语义色(跨主题不变) -->');
  for (const [k, v] of colorEntries(tokens.semanticDefaults)) L.push(`    <color name="${kebab(k)}">${v}</color>`);
  // 顶层默认色别名(= 墨蓝主题值,供 base 主题 / 无主题上下文兜底)。
  for (const f of ['ink', 'surface', 'surfaceHigh', 'outline', 'text', 'textDim', 'primary', 'onPrimary']) {
    L.push(`    <color name="${kebab(f)}">${blue.colors[f]}</color>`);
  }
  L.push('');
  L.push('    <!-- 应用图标专用色:与上游 LinNAS 的蓝色系区分,见 docs/COEXISTENCE.md §6 -->');
  for (const [k, v] of colorEntries(tokens.androidOnly)) {
    if (!k.startsWith('scrim_')) L.push(`    <color name="${kebab(k)}">${v}</color>`);
  }
  const componentColors = colorEntries(tokens.androidComponentColors ?? {});
  if (componentColors.length) {
    L.push('');
    L.push('    <!-- 组件专用色(非主题化):输入框描边、固定强调色、遮罩等,来源 androidComponentColors -->');
    for (const [k, v] of componentColors) L.push(`    <color name="${kebab(k)}">${v}</color>`);
  }
  L.push('');
  themes.forEach((t, i) => {
    L.push(`    <!-- 主题 ${i + 1}:${t.name}(${t.isDark ? '深色' : '浅色'}${i >= 6 ? ',新增' : ''}) -->`);
    for (const f of SEM) L.push(`    <color name="t_${t.key}_${kebab(f)}">${t.colors[f]}</color>`);
    L.push('');
  });
  L.push('    <!-- 主题预览色块(设置页主题选择器) -->');
  for (const t of themes) L.push(`    <color name="sw_${t.key}">${t.preview}</color>`);
  L.push('');
  L.push('    <!-- 播放器遮罩 -->');
  for (const [k, v] of colorEntries(tokens.androidOnly)) {
    if (k.startsWith('scrim_')) L.push(`    <color name="${kebab(k)}">${v}</color>`);
  }
  L.push('</resources>');
  return L.join('\n') + '\n';
}

// ---- 2) Web tokens.css -----------------------------------------------------
function cssVars(obj, indent, prefix = '') {
  return Object.entries(obj).filter(([k]) => !k.startsWith('$')).map(([k, v]) => `${indent}--${prefix}${k}: ${v};`).join('\n');
}
// 把 #RRGGBB 转成带透明度的 rgb() 形式,便于生成固定几何 + 主题色的阴影。
function rgba(hex, alpha) {
  const m = /^#?([0-9a-f]{6})$/i.exec(String(hex).trim());
  if (!m) return String(hex);
  const n = parseInt(m[1], 16);
  const r = (n >> 16) & 255;
  const g = (n >> 8) & 255;
  const b = n & 255;
  return `rgb(${r} ${g} ${b} / ${Math.round(alpha * 100)}%)`;
}
// themeShadow 里每项是 { box, color, alpha }:几何里的 {c} 换成该主题对应的 rgba 颜色。
function themeShadowVars(t, indent) {
  const spec = tokens.webStatic.themeShadow;
  const shadowColor = tokens.webStatic.shadowColor;
  const out = [];
  for (const [k, v] of Object.entries(spec)) {
    if (k.startsWith('$') || !v || typeof v !== 'object') continue;
    const base = v.color === 'shadow' ? shadowColor : (t.colors[v.color] || shadowColor);
    const color = rgba(base, v.alpha);
    out.push(`${indent}--sh-${k}: ${v.box.replace('{c}', color)};`);
  }
  return out.join('\n');
}
function themeBlock(t) {
  const c = t.colors;
  const lines = [
    `  --l-ink: ${c.ink};`, `  --l-surface: ${c.surface};`, `  --l-surface-high: ${c.surfaceHigh};`,
    `  --l-outline: ${c.outline};`, `  --l-text: ${c.text};`, `  --l-text-dim: ${c.textDim};`,
    `  --l-primary: ${c.primary};`, `  --l-on-primary: ${c.onPrimary};`, `  --l-danger: ${c.danger};`,
    `  --l-success: ${c.success};`,
  ];
  const elev = tokens.webStatic.elevation[t.isDark ? 'dark' : 'light'];
  if (!t.isDark && t.cardShadow) lines.push(`  --card-shadow: ${t.cardShadow};`);
  lines.push(cssVars(elev, '  '));
  const ts = themeShadowVars(t, '  ');
  if (ts) lines.push(ts);
  lines.push(`  color-scheme: ${t.isDark ? 'dark' : 'light'};`);
  return lines.join('\n');
}
function genTokensCss() {
  const ws = tokens.webStatic;
  const blue = themes.find((t) => t.key === 'blue');
  const L = [];
  L.push('/* ============================================================');
  L.push('   LinNasPro Web 设计 token —— 由 scripts/gen-tokens.mjs 从 design/tokens.json 生成,勿手改。');
  L.push('   与 Android 端 DESIGN.md / colors.xml 同源;语义层(跨主题不变):');
  L.push('   ink=页面底色 surface=卡片底 surface-high=次级表面 outline=描边/分隔');
  L.push('   text=主文本 text-dim=辅助文本 primary=强调色 on-primary=强调色上的文字');
  L.push('   ============================================================ */');
  L.push('');
  L.push(':root {');
  L.push('  /* ---- 类型(DESIGN.md 1.2) ---- */'); L.push(cssVars(ws.type, '  '));
  L.push(''); L.push('  /* ---- 字重:只保留 400/500/600/700 四级 ---- */'); L.push(cssVars(ws.weight, '  '));
  L.push(''); L.push('  /* ---- 间距(DESIGN.md 1.3,4 的倍数) ---- */'); L.push(cssVars(ws.space, '  '));
  L.push(''); L.push('/* ---- 移动端命中区:小按钮(ghost/sm)在触屏上也要 ≥40px,避免"桌面 36 在手机上偏小"(审核 §三.6)。');
  L.push('      用视口断点而非 data-ui-size,因为这是触控需求,与用户偏好的大小档无关。 ---- */');
  L.push('@media (max-width: 900px) {');
  L.push('  :root {');
  L.push('    --btn-h-sm: 40px;');
  L.push('    --icon-hit-sm: 36px;');
  L.push('  }');
  L.push('}');
  L.push(''); L.push('  /* ---- 圆角(DESIGN.md 1.4) ---- */'); L.push(cssVars(ws.radius, '  '));
  L.push(''); L.push('  /* ---- 组件尺寸(DESIGN.md 1.5) ---- */'); L.push(cssVars(ws.sizes, '  '));
  L.push(''); L.push('  /* ---- 动效(DESIGN.md 1.6:扁平无阴影,150~250ms ease-out) ---- */'); L.push(cssVars(ws.motion, '  '));
  L.push(''); L.push('  /* ---- 卡片浮起阴影:深色扁平无阴影,浅色轻微浮起 ---- */'); L.push('  --card-shadow: none;');
  L.push(''); L.push('  /* ---- 三级纵深(默认深色;浅色主题在各自 data-theme 块覆盖) ---- */'); L.push(cssVars(ws.elevation.dark, '  '));
  L.push(''); L.push('  /* ---- 阴影与内高光尺度(固定暗色,不随主题 ink 走) ---- */'); L.push(cssVars(ws.shadow, '  ', 'sh-'));
  L.push(''); L.push('  /* ---- 布局 ---- */');
  L.push(`  --page-max-fluid: ${ws.pageMaxFluid};`);
  L.push(''); L.push('  /* ---- 品牌点缀色(跨主题不变) ---- */');
  L.push(`  --l-mint: ${tokens.semanticDefaults.mint};`);
  L.push(`  --l-amber: ${tokens.semanticDefaults.amber};`);
  L.push(''); L.push(`  /* ---- 主题 1:${blue.name}(默认深色) ---- */`);
  L.push(themeBlock(blue));
  L.push('}');
  for (const size of ['compact', 'large']) {
    const o = ws.uiSizes[size];
    L.push('');
    L.push(`/* ---- 界面尺寸档位:设置里的「大小」切换,只影响排版与控件,不影响主题 ---- */`);
    L.push(`[data-ui-size='${size}'] {`);
    L.push(cssVars(o.type, '  ')); L.push(cssVars(o.sizes, '  ')); L.push(cssVars(o.space, '  '));
    L.push('}');
  }
  themes.filter((t) => t.webKey).forEach((t, i) => {
    L.push('');
    L.push(`/* ---- 主题 ${i + 2}:${t.name}(${t.isDark ? '深色' : '浅色'}${i >= 5 ? ',新增' : ''}) ---- */`);
    L.push(`[data-theme='${t.webKey}'] {`);
    L.push(themeBlock(t));
    L.push('}');
  });
  return L.join('\n') + '\n';
}

// ---- 3) Compose LinNasComposeTheme.kt --------------------------------------
function kotlinConst(key) { return key.toUpperCase(); }
function genComposeTheme() {
  const L = [];
  L.push('package com.linnaspro.app.compose');
  L.push('');
  L.push('import androidx.compose.ui.graphics.Color');
  L.push('');
  L.push('/**');
  L.push(' * LinNasComposeTheme —— 十主题 → 语义色的**显式映射表**(Phase B 计划项)。');
  L.push(' *');
  L.push(' * 本文件由 scripts/gen-tokens.mjs 从 design/tokens.json 生成,勿手改 themes 表。');
  L.push(' * 纯 Kotlin 数据、不依赖 Android Context:可在 JVM 单测里断言每套主题的');
  L.push(' * 每个语义色、深浅判定与 primary/on-primary,保证 Compose 侧与 XML/CSS 侧不漂移。');
  L.push(' *');
  L.push(' * 运行时主题解析仍由 [LinNasTheme] 通过 `ThemeColors.color(ctx, R.attr.*)` 完成');
  L.push(' * (跟随用户当前选择的主题,无需重建色板);本对象用于:');
  L.push(' *  1) 单测校验十主题色值一致性;');
  L.push(' *  2) 预览 / 无 Context 场景(如 Compose Preview、纯 JVM 测试)按 key 取色板。');
  L.push(' */');
  L.push('object LinNasComposeTheme {');
  L.push('');
  L.push('    /** 主题 key,与 ThemeStore.all 的 key 一致。 */');
  for (const t of themes) L.push(`    const val ${kotlinConst(t.key)} = "${t.key}"`);
  L.push('');
  L.push('    /** 十套主题的显式 token;key 与 ThemeStore 同源。 */');
  L.push('    val themes: Map<String, LinNasColors> = linkedMapOf(');
  themes.forEach((t, i) => {
    const c = t.colors;
    const hx = (v) => '0xFF' + v.replace('#', '').toUpperCase() + '.toInt()';
    L.push(`        ${kotlinConst(t.key)} to LinNasColors.of(`);
    L.push(`            ink = ${hx(c.ink)}, surface = ${hx(c.surface)},`);
    L.push(`            surfaceHigh = ${hx(c.surfaceHigh)}, outline = ${hx(c.outline)},`);
    L.push(`            text = ${hx(c.text)}, textDim = ${hx(c.textDim)},`);
    L.push(`            primary = ${hx(c.primary)}, onPrimary = ${hx(c.onPrimary)},`);
    L.push(`            danger = ${hx(c.danger)}, success = ${hx(c.success)},`);
    L.push(`        ),${i < themes.length - 1 ? '' : ''}`);
  });
  L.push('    )');
  L.push('');
  L.push('    /** 按 key 取色板;未知 key 回退到墨蓝(与 ThemeStore 默认一致)。 */');
  L.push('    fun of(key: String): LinNasColors = themes[key] ?: themes.getValue(BLUE)');
  L.push('');
  L.push('    /** 十主题 key 顺序,与 ThemeStore.all 一致。 */');
  L.push(`    val keys: List<String> = listOf(${tokens.themeStoreOrder.map((k) => kotlinConst(k)).join(', ')})`);
  L.push('');
  L.push('    /** 深色主题 key 集合。 */');
  L.push(`    val darkKeys: Set<String> = setOf(${tokens.themeStoreOrder.filter((k) => themes.find((t) => t.key === k).isDark).map((k) => kotlinConst(k)).join(', ')})`);
  L.push('');
  L.push('    /** Color 的十六进制字符串,便于单测断言与日志。 */');
  L.push('    fun Color.hex(): String = String.format(');
  L.push('        "#%02X%02X%02X%02X",');
  L.push('        (alpha * 255).toInt(), (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt(),');
  L.push('    )');
  L.push('}');
  return L.join('\n') + '\n';
}

// ---- write -----------------------------------------------------------------
const out = {
  colorsXml: join(root, 'android/app/src/main/res/values/colors.xml'),
  tokensCss: join(root, 'web/src/styles/tokens.css'),
  composeTheme: join(root, 'android/app/src/main/java/com/linnaspro/app/compose/LinNasComposeTheme.kt'),
};
writeFileSync(out.colorsXml, genColorsXml());
writeFileSync(out.tokensCss, genTokensCss());
writeFileSync(out.composeTheme, genComposeTheme());
console.log('generated 3 files from design/tokens.json:');
console.log('  ' + out.colorsXml);
console.log('  ' + out.tokensCss);
console.log('  ' + out.composeTheme);
