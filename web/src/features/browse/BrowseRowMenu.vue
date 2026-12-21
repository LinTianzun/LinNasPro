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