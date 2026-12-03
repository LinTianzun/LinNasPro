<script setup lang="ts">
// 设置页的一张「分节卡片」:标题可折叠、可加一句副作用说明、危险分组换描边。
// 窄屏默认收起(点标题展开),桌面默认展开 —— 与方案 A 的移动端手风琴一致。
import { onMounted, ref } from 'vue'
import LnIcon from '@/components/ui/LnIcon.vue'

const props = withDefaults(
  defineProps<{
    id: string
    title: string
    desc?: string
    danger?: boolean
    defaultOpen?: boolean
  }>(),
  { desc: '', danger: false, defaultOpen: true },
)

const open = ref(props.defaultOpen)

onMounted(() => {
  if (props.defaultOpen && window.innerWidth <= 900) open.value = false
})
</script>

<template>
  <section :id="id" class="set__sec" :class="{ 'set__sec--danger': danger }" :data-testid="`sec-${id}`">
    <button class="set__sec-h" type="button" :aria-expanded="open" @click="open = !open">
      <span class="set__sec-t">{{ title }}</span>
      <LnIcon class="set__sec-chev" :class="{ 'set__sec-chev--open': open }" name="next" :size="14" />
    </button>
    <p v-if="desc" class="set__sec-d">{{ desc }}</p>
    <div v-show="open" class="set__sec-body">
      <slot />
    </div>
  </section>
</template>

<style scoped>
.set__sec {
  padding: var(--sp-3);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  scroll-margin-top: 24px;
}
.set__sec + .set__sec { margin-top: var(--sp-3); }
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
  font-size: var(--fs-sm);
  font-weight: 650;
  text-align: left;
  cursor: pointer;
}
.set__sec-chev {
  flex: none;
  color: var(--l-text-dim);
  transition: transform var(--dur-fast) var(--ease);
}
.set__sec-chev--open { transform: rotate(90deg); }
.set__sec-d {
  margin: 4px 0 0;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  line-height: 1.55;
}
.set__sec-body {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  margin-top: var(--sp-2);
}
</style>
