<script setup lang="ts">
// 设置页的一张「分节卡片」:标题可折叠、可加一句副作用说明、危险分组换描边。
// 窄屏默认收起(点标题展开),桌面默认展开 —— 与方案 A 的移动端手风琴一致。
import { computed, onMounted, ref } from 'vue'
import LnIcon from '@/components/ui/LnIcon.vue'

const props = withDefaults(
  defineProps<{
    id: string
    title: string
    desc?: string
    danger?: boolean
    defaultOpen?: boolean
    badge?: string
  }>(),
  { desc: '', danger: false, defaultOpen: true, badge: '' },
)

/** 头部徽标:危险分组默认标「危险」,调用方也可以用 badge 自定义。 */
const badgeText = computed(() => props.badge || (props.danger ? '危险' : ''))

const open = ref(props.defaultOpen)

onMounted(() => {
  if (!props.defaultOpen || window.innerWidth > 900) return
  // 移动端只把「第二张之后」收起:首张保持展开,否则整页进去全是收起状态、看不到任何内容。
  const el = document.getElementById(props.id)
  const siblings = el?.parentElement?.querySelectorAll(':scope > .set__sec') ?? []
  if (siblings.length > 1 && siblings[0] !== el) open.value = false
})
</script>

<template>
  <section
    :id="id"
    class="set__sec"
    :class="{ 'set__sec--danger': danger, 'set__sec--open': open }"
    :data-testid="`sec-${id}`"
  >
    <button class="set__sec-h" type="button" :aria-expanded="open" @click="open = !open">
      <span class="set__sec-t">{{ title }}</span>
      <span class="set__sec-hright">
        <span v-if="badgeText" class="set__sec-badge">{{ badgeText }}</span>
        <LnIcon class="set__sec-chev" :class="{ 'set__sec-chev--open': open }" name="chevron-down" :size="15" />
      </span>
    </button>
    <p v-if="desc" class="set__sec-d">{{ desc }}</p>
    <div v-show="open" class="set__sec-body">
      <slot />
    </div>
  </section>
</template>

<style scoped>
/* 分节卡片:20px 内边距、16px 圆角、统一头部(标题 15px/600 + 右侧可选徽标)。
 * 卡片之间的间距交给父级 flex gap,这里不再用 margin,避免两边叠加。 */
.set__sec {
  padding: var(--sp-5);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  background: var(--l-surface);
  scroll-margin-top: calc(var(--header-h) + var(--sp-4));
  transition: border-color var(--dur-fast) var(--ease);
}
.set__sec--danger { border-color: var(--l-danger, #e5534b); }
.set__sec-h {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-2);
  width: 100%;
  padding: 0;
  color: var(--l-text);
  font: inherit;
  font-size: var(--fs-md);
  font-weight: 600;
  letter-spacing: -0.005em;
  text-align: left;
  cursor: pointer;
}
.set__sec-hright {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  flex: none;
}
.set__sec-badge {
  padding: 1px 8px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-pill);
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
  font-weight: 600;
  letter-spacing: 0.04em;
  line-height: 1.5;
}
.set__sec--danger .set__sec-badge {
  border-color: var(--l-danger, #e5534b);
  border-color: transparent;  border-color: color-mix(in srgb, var(--l-danger, #e5534b) 42%, transparent);
  background: rgb(229 83 75 / 12%);
  background: transparent;  background: color-mix(in srgb, var(--l-danger, #e5534b) 12%, transparent);
  color: var(--l-danger, #e5534b);
}
.set__sec-chev {
  flex: none;
  color: var(--l-text-dim);
  transition: transform var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
.set__sec-chev { transform: rotate(-90deg); }
.set__sec-chev--open { transform: rotate(0deg); color: var(--l-primary); }
.set__sec-d {
  margin: 6px 0 0;
  max-width: 72ch;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  line-height: 1.6;
}
.set__sec-body {
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
  margin-top: var(--sp-3);
}
/* 展开时用一条细线与头部隔开,收起时不出现多余的横线 */
.set__sec--open .set__sec-body {
  padding-top: var(--sp-3);
  border-top: var(--stroke) solid var(--l-outline);
}
</style>
