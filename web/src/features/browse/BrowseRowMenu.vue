<script setup lang="ts">
// 文件浏览页的行内浮动菜单弹层:桌面按点击坐标定位,窄屏(≤720)收敛为底部上滑动作面板。
// 独立成组件是为了把 BrowseView 压回行数守卫内,逻辑仍由 useBrowseRowMenu 持有。
import LnIcon from '@/components/ui/LnIcon.vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import type { RowMenuState } from './useBrowseRowMenu'

const props = defineProps<{ menu: RowMenuState | null }>()
const emit = defineEmits<{
  (e: 'select', key: string): void
  (e: 'close'): void
}>()
</script>

<template>
  <Teleport to="body">
    <div
      v-if="props.menu"
      class="rowmenu-mask"
      :class="{ 'rowmenu-mask--sheet': props.menu.sheet }"
      @click="emit('close')"
      @contextmenu.prevent="emit('close')"
    >
      <div
        class="rowmenu ln-pop"
        :class="{ 'rowmenu--sheet': props.menu.sheet }"
        :style="props.menu.sheet ? undefined : { left: `${props.menu.x}px`, top: `${props.menu.y}px` }"
        :role="props.menu.sheet ? 'dialog' : undefined"
        :aria-label="props.menu.sheet ? '更多操作' : undefined"
      >
        <span v-if="props.menu.sheet" class="rowmenu__handle" aria-hidden="true" />
        <template v-for="(it, idx) in props.menu.items" :key="it.key">
          <p
            v-if="it.group && (idx === 0 || props.menu.items[idx - 1].group !== it.group)"
            class="rowmenu__group ln-pop__head"
            :class="{ 'rowmenu__group--first': idx === 0 }"
          >{{ it.group }}</p>
          <div
            v-if="it.group && idx > 0 && props.menu.items[idx - 1].group !== it.group && it.group === '危险'"
            class="ln-pop__sep"
            aria-hidden="true"
          />
          <button
            class="rowmenu__item ln-pop__item"
            :class="{ 'ln-pop__item--danger': it.danger, 'ln-pop__item--disabled': it.disabled }"
            type="button"
            @click.stop="emit('select', it.key)"
          >
            <LnIcon v-if="it.icon" :name="it.icon" :size="15" class="ln-pop__icon" />
            <span class="ln-pop__label">{{ it.label }}</span>
          </button>
        </template>
        <LnBtn v-if="props.menu.sheet" class="rowmenu__cancel" variant="ghost" block @click="emit('close')">取消</LnBtn>
      </div>
    </div>
  </Teleport>
</template>

<style scoped>
/* 行内浮动菜单:样式必须跟着组件本身走(BrowseView 的 scoped 样式命中不到本组件
   Teleport 到 body 的 DOM,曾导致 .rowmenu 丢定位、掉进文档流把页面顶高/抖动)。 */
.rowmenu-mask {
  position: fixed;
  inset: 0;
  z-index: 1100;
}
.rowmenu {
  position: fixed;
  min-width: 204px;
  padding: var(--sp-2);
  z-index: 1101;
  max-height: min(70vh, 560px);
  overflow-y: auto;
  border-radius: var(--radius-lg);
}
/* 行菜单分组标题(传输 / 组织 / 管理 / 危险) */
.rowmenu__group {
  margin: 0;
  padding: 8px 10px 4px;
  color: var(--l-text-dim);
  font-size: var(--fs-caption);
  font-weight: 600;
  letter-spacing: 0.04em;
  user-select: none;
}
.rowmenu__group--first { padding-top: 2px; }
.rowmenu :deep(.ln-pop__sep) { margin: 4px 6px 2px; }
.rowmenu :deep(.ln-pop__item + .ln-pop__item) { margin-top: 1px; }
.rowmenu :deep(.ln-pop__item) { height: 36px; }
.rowmenu__item--disabled { opacity: 0.45; }
/* 窄屏:底部上滑动作面板(替代按鼠标坐标定位的浮动菜单,按钮更大、单手可达)。 */
.rowmenu-mask--sheet {
  display: flex;
  align-items: flex-end;
  justify-content: center;
  background: rgb(15 23 42 / 32%);
  animation: rowsheet-fade var(--dur-fast) var(--ease);
}
.rowmenu.rowmenu--sheet {
  left: 0;
  right: 0;
  top: auto;
  bottom: 0;
  width: min(100%, 520px);
  min-width: 0;
  max-height: min(78vh, 620px);
  margin: 0 auto;
  padding: 8px var(--sp-3) calc(var(--sp-3) + env(safe-area-inset-bottom, 0px));
  border: var(--stroke) solid var(--l-outline);
  border-bottom: 0;
  border-radius: var(--radius-lg) var(--radius-lg) 0 0;
  background: var(--l-surface);
  box-shadow: var(--sh-ink-5);
  animation: rowsheet-up var(--dur) var(--ease);
}
.rowmenu__handle {
  display: block;
  width: 36px;
  height: 4px;
  margin: 0 auto var(--sp-2);
  border-radius: var(--radius-pill);
  background: var(--l-outline);
  flex: none;
}
.rowmenu--sheet .rowmenu__group { padding: 10px 10px 4px; }
.rowmenu--sheet :deep(.ln-pop__item) { height: var(--touch-target); font-size: var(--fs-md); }
.rowmenu__cancel { margin-top: var(--sp-2); color: var(--l-text-dim); }
@keyframes rowsheet-up {
  from { transform: translateY(100%); }
  to { transform: translateY(0); }
}
@keyframes rowsheet-fade {
  from { opacity: 0; }
  to { opacity: 1; }
}
@media (prefers-reduced-motion: reduce) {
  .rowmenu-mask--sheet,
  .rowmenu.rowmenu--sheet { animation: none; }
}
</style>