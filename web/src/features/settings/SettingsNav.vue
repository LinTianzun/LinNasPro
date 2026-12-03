<script setup lang="ts">
// 「系统设置」左侧分组导航:分组 + 搜索。
// 搜索是「按设置项找分组」而不是筛字段,所以命中后点一下就能跳到对应小节。
import { computed, ref, watch } from 'vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import { searchSettingsNav, visibleSettingsNav, type SettingsNavItem } from './settingsNav'

const props = withDefaults(defineProps<{ isAdmin?: boolean; active?: string; query: string }>(), {
  isAdmin: false,
  active: '',
})

/** 窄屏把分组收进一个折叠按钮,避免导航占满整屏。 */
const openMobile = ref(false)
const activeLabel = computed(
  () => visibleSettingsNav(props.isAdmin).flatMap((g) => g.items).find((it) => it.key === props.active)?.label ?? '分组',
)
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
/** 搜索时扁平展示,不搜索时按分组展示(空分组自动隐藏)。 */
const groups = computed(() =>
  visibleSettingsNav(props.isAdmin)
    .map((g) => ({ title: g.title, items: g.items.filter((it) => hits.value.includes(it)) }))
    .filter((g) => g.items.length > 0),
)
</script>

<template>
  <aside class="settings-nav" data-testid="settings-nav">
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
      {{ activeLabel }}
      <LnIcon :name="openMobile ? 'prev' : 'more'" :size="14" />
    </button>

    <div class="settings-nav__list" :class="{ 'settings-nav__list--open': openMobile }">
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
        @click="emit('select', it)"
      >
        {{ it.label }}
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
  padding: var(--sp-2);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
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
  height: 32px;
  padding: 0 var(--sp-2) 0 28px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-sm);
  background: var(--l-bg);
  color: var(--l-text);
  font: inherit;
  font-size: var(--fs-caption);
}
.settings-nav__input:focus {
  outline: none;
  border-color: var(--l-primary);
  box-shadow: 0 0 0 3px rgb(40 91 200 / 14%);
}
.settings-nav__group {
  margin: var(--sp-2) 0 2px;
  padding: 0 var(--sp-2);
  font-size: var(--fs-caption);
  font-weight: 600;
  color: var(--l-text-dim);
  letter-spacing: 0.02em;
}
.settings-nav__group:first-of-type { margin-top: 0; }
.settings-nav__item {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  height: 32px;
  padding: 0 var(--sp-2);
  border-radius: var(--radius-sm);
  color: var(--l-text);
  font-size: var(--fs-sm);
  text-align: left;
  cursor: pointer;
  transition: background var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
.settings-nav__item:hover { background: var(--l-surface-high); }
.settings-nav__item--on {
  background: var(--l-primary-weak, rgb(40 91 200 / 10%));
  color: var(--l-primary);
  font-weight: 600;
}
.settings-nav__toggle { display: none; }
.settings-nav__hint,
.settings-nav__empty {
  margin: var(--sp-2) 0 0;
  padding: 0 var(--sp-2);
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  line-height: 1.5;
}

@media (max-width: 900px) {
  .settings-nav { position: static; }
  .settings-nav__toggle {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: var(--sp-2);
    height: 34px;
    margin-bottom: 4px;
    padding: 0 var(--sp-2);
    border-radius: var(--radius-sm);
    background: var(--l-surface-high);
    color: var(--l-text);
    font-size: var(--fs-sm);
    font-weight: 600;
  }
  .settings-nav__list { display: none; }
  .settings-nav__list--open { display: block; }
}
</style>
