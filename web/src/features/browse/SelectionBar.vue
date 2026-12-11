<script setup lang="ts">
// 底部多选操作栏:文件浏览用固定六件套;聚合范围(收藏/合集/分享/回收站)
// 通过 actions 注入各自的动作,共用同一条浮动条与同一套定位逻辑。
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import type { SelBarAction } from './selBar'

const props = withDefaults(
  defineProps<{
    count: number
    total: number
    canWrite: boolean
    /** 距视口底部的最小距离:默认让开列表底部的统计行,避免压住「文件夹 X · 文件 Y」。 */
    offsetBottom?: number
    /** 自定义动作列表;传了就用它替代默认六件套(聚合范围使用)。 */
    actions?: SelBarAction[]
    /**
     * 内联模式:跟随文档流排布(保险箱把批量条钉在统计行正上方)。
     * 不悬浮、不投影、不可拖动,也不读上次记住的悬浮坐标 —— 调用方负责把它放进流式容器。
     */
    inline?: boolean
  }>(),
  { offsetBottom: 16, actions: undefined, inline: false },
)
const emit = defineEmits<{
  move: []
  copy: []
  collect: []
  fav: []
  zip: []
  remove: []
  clear: []
  /** 自定义动作点击,payload 为 SelBarAction.key。 */
  action: [key: string]
}>()

// ---- 拖拽定位(记住位置):默认底部居中,拖过之后按 saved 坐标贴边 ----
// 内联模式完全不参与:它由父容器排版,拖动/记忆位置对它是干扰。
const LS_KEY = 'linnas_selbar_pos'
const bar = ref<HTMLElement | null>(null)
const pos = ref<{ x: number; y: number } | null>(null)
let drag: { id: number; dx: number; dy: number; moved: boolean } | null = null

function clampTo(v: { x: number; y: number }) {
  const el = bar.value
  const w = el?.offsetWidth ?? 320
  const h = el?.offsetHeight ?? 48
  return {
    x: Math.max(8, Math.min(window.innerWidth - w - 8, v.x)),
    y: Math.max(8, Math.min(window.innerHeight - h - 8, v.y)),
  }
}

function onDown(e: PointerEvent) {
  const el = bar.value
  if (!el) return
  const r = el.getBoundingClientRect()
  drag = { id: e.pointerId, dx: e.clientX - r.left, dy: e.clientY - r.top, moved: false }
  el.setPointerCapture(e.pointerId)
}

function onMove(e: PointerEvent) {
  if (!drag || drag.id !== e.pointerId) return
  drag.moved = true
  pos.value = clampTo({ x: e.clientX - drag.dx, y: e.clientY - drag.dy })
}

function onUp(e: PointerEvent) {
  if (!drag || drag.id !== e.pointerId) return
  const moved = drag.moved
  drag = null
  if (!moved) return
  if (pos.value) localStorage.setItem(LS_KEY, JSON.stringify(pos.value))
}

onMounted(() => {
  // 内联模式由父容器排版,不该被上次记住的悬浮坐标顶到视口某处。
  if (props.inline) return
  try {
    const raw = localStorage.getItem(LS_KEY)
    if (raw) pos.value = clampTo(JSON.parse(raw) as { x: number; y: number })
  } catch {
    pos.value = null
  }
  window.addEventListener('resize', onResize)
})
onBeforeUnmount(() => window.removeEventListener('resize', onResize))
function onResize() {
  if (pos.value) pos.value = clampTo(pos.value)
}

/** 悬浮模式的定位样式;内联模式交给 CSS,不写内联样式。 */
const barStyle = computed(() => {
  if (props.inline) return undefined
  if (pos.value) {
    return { left: `${pos.value.x}px`, top: `${pos.value.y}px`, bottom: 'auto', transform: 'none' }
  }
  return { bottom: `${props.offsetBottom}px`, '--selbar-gap': `${props.offsetBottom}px` }
})
</script>

<template>
  <div
    ref="bar"
    class="selbar"
    data-testid="selbar"
    :class="{ 'selbar--pinned': pos, 'selbar--inline': props.inline }"
    :style="barStyle"
  >
    <span
      v-if="!props.inline"
      class="selbar__grip"
      title="拖动可移动位置"
      data-testid="selbar-grip"
      @pointerdown="onDown"
      @pointermove="onMove"
      @pointerup="onUp"
      @pointercancel="onUp"
    >⋮⋮</span>
    <span class="selbar__count">已选 {{ count }}/{{ total }}</span>
    <div class="selbar__actions">
      <!-- 聚合范围:动作由调用方按 scope 注入,不再为四个 scope 各写一套按钮。 -->
      <template v-if="props.actions">
        <LnBtn
          v-for="a in props.actions"
          :key="a.key"
          :variant="a.variant ?? 'tonal'"
          size="sm"
          :icon="a.icon"
          :title="a.label"
          :disabled="a.disabled"
          :data-testid="a.testid"
          @click="emit('action', a.key)"
        >
          {{ a.label }}
        </LnBtn>
      </template>
      <template v-else>
        <LnBtn variant="tonal" size="sm" icon="move" :disabled="!canWrite" @click="emit('move')">移动</LnBtn>
        <LnBtn variant="tonal" size="sm" icon="copy" :disabled="!canWrite" @click="emit('copy')">复制</LnBtn>
        <LnBtn variant="tonal" size="sm" icon="film" @click="emit('collect')">加入合集</LnBtn>
        <LnBtn variant="tonal" size="sm" icon="star" data-testid="selbar-fav" @click="emit('fav')">加入收藏夹</LnBtn>
        <LnBtn variant="tonal" size="sm" icon="download" @click="emit('zip')">打包下载</LnBtn>
        <LnBtn variant="danger" size="sm" icon="trash" :disabled="!canWrite" @click="emit('remove')">删除</LnBtn>
      </template>
      <LnBtn variant="ghost" size="sm" icon="x" title="取消选择" data-testid="selbar-clear" @click="emit('clear')">取消</LnBtn>
    </div>
  </div>
</template>

<style scoped>
.selbar {
  position: fixed;
  left: 50%;
  bottom: var(--selbar-gap, var(--sp-4));
  transform: translateX(-50%);
  z-index: 500;
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  padding: var(--sp-2) var(--sp-4);
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  box-shadow: 0 6px 24px rgb(15 23 42 / 0.35);
  box-shadow: 0 6px 24px color-mix(in srgb, var(--l-ink) 35%, transparent);
  /* 固定定位且 left:50% 时,auto 宽度只会按「屏幕右半边」做 shrink-to-fit,
     会把最后几个按钮挤到横向滚动区里 —— 显式用 max-content 才能真正按内容撑开 */
  width: max-content;
  max-width: min(96vw, 920px);
  flex-wrap: nowrap;
  user-select: none;
  touch-action: none;
}
.selbar--pinned { cursor: grab; }
.selbar__grip {
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
  letter-spacing: -1px;
  cursor: grab;
}
.selbar__count {
  font-size: var(--fs-sm);
  color: var(--l-primary);
  font-weight: 600;
  flex: none;
}
.selbar__actions {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  /* 永远一行:不换行,也不让按钮被压缩(压缩会把按钮文字挤成两行,看着还是两行) */
  flex-wrap: nowrap;
  min-width: 0;
  overflow-x: auto;
  scrollbar-width: none;
}
.selbar__actions :deep(.ln-btn) {
  flex: 0 0 auto;
}
.selbar__actions :deep(.ln-btn__text) {
  white-space: nowrap;
}
.selbar__actions::-webkit-scrollbar { display: none; }
/* 窄屏(手机/缩小的窗口)收紧间距与按钮内边距,保证六个操作仍在同一行 */
@media (max-width: 640px) {
  .selbar { gap: var(--sp-2); padding: var(--sp-2) var(--sp-3); max-width: calc(100vw - 16px); }
  .selbar__actions { gap: 4px; }
  .selbar__actions :deep(.ln-btn) { padding-inline: 8px; }
  .selbar__actions :deep(.ln-btn__text) { display: none; }
}

/* 内联模式(放在最后:与上面的窄屏规则同优先级,靠顺序取胜):
   跟随文档流排布,占满父容器宽度,不悬浮、不投影、不参与拖动。
   高度必须压住(整条 ≤36px):保险箱底部只允许「一条 32px 批量条 + 26px 统计行」,
   批量条一旦换行,底部区块就会翻倍增高,用户会再抱怨「底部占太多、内容区被挤」。 */
.selbar--inline {
  position: static;
  left: auto;
  bottom: auto;
  transform: none;
  width: 100%;
  max-width: none;
  box-shadow: none;
  border-radius: var(--radius-md);
  padding: 2px var(--sp-3);
  gap: var(--sp-2);
  touch-action: auto;
  /* 单行:动作再多也不换行。 */
  flex-wrap: nowrap;
}
.selbar--inline .selbar__count { font-size: var(--fs-xs); }
/* 七个动作挤在一条里:按钮高度 36 → 28、内边距与间距收紧,整条高度 32px。
   真的还放不下就整条横向滚动(overflow-x),绝不允许把按钮裁在视野外。 */
.selbar--inline .selbar__actions {
  flex: 1 1 auto;
  flex-wrap: nowrap;
  gap: 4px;
  overflow-x: auto;
}
.selbar--inline .selbar__actions :deep(.ln-btn) {
  min-height: 28px;
  padding-inline: 8px;
  gap: 5px;
  font-size: var(--fs-xs);
}
/* 真正窄的窗口(<720px)才降级:按钮只留图标(title 保留中文)。
   注意这里仍然**不换行**:390px 下内容列只有 ~148px(左侧范围栏 140 + 右侧详情栏 208 挤的),
   七个图标分两行都放不下,一旦 wrap 就会变成 3~4 行(实测 118px 高),把内容区彻底挤没。
   保持单行 + 横向滚动,至少底部只有 34px,且按钮都在、都能滚到。 */
@media (max-width: 719px) {
  .selbar--inline .selbar__actions :deep(.ln-btn__text) { display: none; }
}
</style>

<style>
/* 内联批量条按「内容区实际宽度」决定是否显示按钮文字。
   为什么不用媒体查询:右侧详情栏开/关会让内容区宽度差 350px+,而视口宽度完全一样。
   容器是 VaultView 里的 .vault__foot(container-type: inline-size)。
   阈值 560px = 7 个带文字按钮(466) + 计数(56) + 间距(8) + 内边距(24) + 少量余量;
   不够就把文字收成图标(title 仍是中文),按钮仍单行、仍可点。 */
@container (max-width: 559px) {
  .selbar--inline .selbar__actions .ln-btn__text { display: none; }
  /* 图标态再把左右内边距收到 6px,7 个图标 + 计数才塞得进 ~300px 的内容区。
     选择器故意写成 .ln-btn.ln-btn.ln-btn:scoped 规则带了 [data-v] 属性选择器,
     同权重下靠源码顺序决胜负太脆,这里直接抬一档权重。 */
  .selbar--inline .selbar__actions .ln-btn.ln-btn.ln-btn { padding-inline: 6px; }
}
</style>
