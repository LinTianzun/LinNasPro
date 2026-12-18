<script setup lang="ts">
// 「系统设置」左侧分组导航:分组 + 搜索 + 图标。
//
// 一项一页,所以导航是「视图列表」而不是「目录」:点哪一项,右侧就只显示那一页,
// 激活项用左侧色条 + 主色文字标记,视觉上和正文标题一一对应。
import { computed, ref, watch } from 'vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import { searchSettingsNav, visibleSettingsNav, type SettingsNavItem } from './settingsNav'

const props = withDefaults(defineProps<{ isAdmin?: boolean; active?: string; query: string }>(), {
  isAdmin: false,
  active: '',
})

/** 窄屏把分组收进一个折叠按钮,避免导航占满整屏。 */
const openMobile = ref(false)
const activeItem = computed(
  () => visibleSettingsNav(props.isAdmin).flatMap((g) => g.items).find((it) => it.key === props.active) ?? null,
)
/** 当前激活项所属分组(移动端折叠时,顶部显示「分组名 · 项数」)。 */
const activeGroup = computed(() => visibleSettingsNav(props.isAdmin).find((g) => g.items.some((it) => it.key === props.active)) ?? null)
watch(
  () => props.active,
  () => {
    openMobile.value = false
  },
)
const emit = defineEmits<{
  (e: 'select', item: SettingsNavItem): void
  (e: 'update:query', value: string): void
}>()

const hits = computed(() => searchSettingsNav(props.query, props.isAdmin))
const searching = computed(() => props.query.trim().length > 0)
/** 搜索时按分组展示命中的项(空分组自动隐藏)。 */
const groups = computed(() =>
  visibleSettingsNav(props.isAdmin)
    .map((g) => ({ title: g.title, items: g.items.filter((it) => hits.value.includes(it)) }))
    .filter((g) => g.items.length > 0),
)
</script>

<template>
  <aside class="settings-nav" data-testid="settings-nav" aria-label="设置分组">
    <div class="settings-nav__search">
      <LnIcon name="search" :size="14" class="settings-nav__search-ic" />
      <input
        :value="query"
        class="settings-nav__input"
        type="search"
        placeholder="搜索设置…"
        aria-label="搜索设置"
        data-testid="settings-search"
        @input="emit('update:query', ($event.target as HTMLInputElement).value)"
      />
    </div>

    <p v-if="searching" class="settings-nav__hint" data-testid="settings-search-count">
      搜索结果 {{ hits.length }} 项
    </p>

    <button
      type="button"
      class="settings-nav__toggle"
      data-testid="settings-nav-toggle"
      :aria-expanded="openMobile"
      @click="openMobile = !openMobile"
    >
      <span class="settings-nav__toggle-in">
        <LnIcon v-if="activeItem" :name="activeItem.icon" :size="16" />
        <span v-if="activeGroup" class="settings-nav__toggle-label">
          {{ activeGroup.title }}<small class="settings-nav__toggle-count"> · {{ activeGroup.items.length }} 项</small>
        </span>
        <span v-else>{{ activeItem?.label ?? '选择分组' }}</span>
      </span>
      <LnIcon name="chevron-down" :size="14" class="settings-nav__chev" :class="{ 'settings-nav__chev--open': openMobile }" />
    </button>

    <!-- 窄屏默认收起;搜索时强制展开,否则结果与空态都被藏起来 -->
    <div class="settings-nav__list" :class="{ 'settings-nav__list--open': openMobile || searching }">
      <template v-for="g in groups" :key="g.title">
        <p class="settings-nav__group">{{ g.title }}</p>
        <button
          v-for="it in g.items"
          :key="it.key"
          type="button"
          class="settings-nav__item"
          :class="{ 'settings-nav__item--on': active === it.key }"
          :data-testid="`settings-nav-${it.key}`"
          :title="it.desc"
          :aria-current="active === it.key ? 'page' : undefined"
          @click="emit('select', it)"
        >
          <LnIcon class="settings-nav__ic" :name="it.icon" :size="16" />
          <span class="settings-nav__label">{{ it.label }}</span>
        </button>
      </template>

      <p v-if="groups.length === 0" class="settings-nav__empty" data-testid="settings-search-empty">
        没有匹配的设置项,换个词试试(例如「转码」「回收站」「唤醒」)。
      </p>
    </div>
  </aside>
</template>

<style scoped>
.settings-nav {
  position: sticky;
  top: var(--sp-3);
  display: flex;
  flex-direction: column;
  gap: 2px;
  width: 100%;
  max-height: calc(100vh - var(--sp-6));
  overflow: auto;
  padding: 10px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  background: var(--l-surface);
  /* 顶边一道内阴影高光,让导航卡从页面底色上"浮"起来 */
  box-shadow: var(--sh-hl-soft);
  scrollbar-width: thin;
}
.settings-nav__search {
  position: relative;
  display: flex;
  align-items: center;
  margin-bottom: var(--sp-2);
}
.settings-nav__search-ic {
  position: absolute;
  left: 9px;
  color: var(--l-text-dim);
  pointer-events: none;
}
.settings-nav__input {
  width: 100%;
  height: 34px;
  padding: 0 var(--sp-2) 0 28px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-sm);
  background: var(--l-surface-high);
  color: var(--l-text);
  font: inherit;
  font-size: var(--fs-caption);
  transition: border-color var(--dur-fast) var(--ease), box-shadow var(--dur-fast) var(--ease);
}
.settings-nav__input:focus {
  outline: none;
  border-color: var(--l-primary);
  box-shadow: var(--sh-ring-primary);
}
/* 分组标题:11px / 字距 0.08em 的小号大写风格,只做节奏不抢内容 */
.settings-nav__group {
  margin: var(--sp-3) 0 4px;
  padding: 0 10px;
  font-size: var(--fs-xs);
  font-weight: 650;
  color: var(--l-text-dim);
  letter-spacing: 0.08em;
  text-transform: uppercase;
}
.settings-nav__group:first-of-type { margin-top: 0; }
.settings-nav__item {
  position: relative;
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  width: 100%;
  min-height: var(--icon-hit);
  padding: 0 10px 0 12px;
  border-radius: var(--radius-sm);
  color: var(--l-text);
  font-size: var(--fs-sm);
  text-align: left;
  cursor: pointer;
  transition: background var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
.settings-nav__item:hover { background: var(--l-surface-high); }
.settings-nav__ic { flex: none; color: var(--l-text-dim); transition: color var(--dur-fast) var(--ease); }
.settings-nav__label {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
/* 当前项:主色实心胶囊 + 白色文字/图标 + 轻投影(比淡底 + 左条更醒目、也更干净) */
.settings-nav__item--on {
  background: var(--l-primary);
  color: #fff;
  font-weight: 600;
  /* 旧 WebView 回退:不支持 color-mix 时用固定深色投影 */
  box-shadow: var(--sh-ink-lift);
}
.settings-nav__item--on:hover { background: var(--l-primary); color: #fff; }
.settings-nav__item--on .settings-nav__ic { color: #fff; }
.settings-nav__item--on .settings-nav__label { color: #fff; }
.settings-nav__toggle { display: none; }
.settings-nav__chev {
  flex: none;
  color: var(--l-text-dim);
  transition: transform var(--dur) var(--ease), color var(--dur-fast) var(--ease);
}
.settings-nav__hint,
.settings-nav__empty {
  margin: var(--sp-2) 0 0;
  padding: 0 var(--sp-2);
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  line-height: 1.5;
}

@media (max-width: 900px) {
  .settings-nav { position: static; max-height: none; overflow: visible; }
  /* 折叠按钮:加深描边 + 更亮的箭头,一眼能看出可以点开 */
  .settings-nav__toggle {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: var(--sp-2);
    min-height: var(--touch-target);
    margin-bottom: 6px;
    padding: 0 var(--sp-3);
    border: var(--stroke) solid var(--l-outline);
    border: var(--stroke) solid color-mix(in srgb, var(--l-text) 20%, transparent);
    border-radius: var(--radius-sm);
    background: var(--l-surface);
    color: var(--l-text);
    font-size: var(--fs-sm);
    font-weight: 600;
  }
  .settings-nav__toggle-in { display: flex; align-items: center; gap: var(--sp-2); min-width: 0; }
  .settings-nav__toggle-label { display: flex; align-items: baseline; gap: 4px; min-width: 0; }
  .settings-nav__toggle-count { font-weight: 500; color: var(--l-text-dim); white-space: nowrap; }
  .settings-nav__chev { color: var(--l-text); }
  .settings-nav__chev--open { transform: rotate(180deg); color: var(--l-primary); }
  .settings-nav__list { display: none; }
  .settings-nav__list--open { display: block; }
  .settings-nav__item { min-height: var(--touch-target); }
}
</style>
