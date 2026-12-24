<script lang="ts">
// 多实例共享的模块级状态(title 序号 + 滚动锁计数)。
// 放在非 setup 的 <script> 块里才是真正的模块级:script setup 的顶层 let 每个实例各有一份,
// 计数栈会互相清零;且必须先于 setup 使用(TDZ)。
let lnModalSeq = 0
let lnModalLockCount = 0
</script>
<script setup lang="ts">
// 模态对话框:Teleport + 遮罩 + ESC 关闭 + Enter 触发主按钮;radius-xl 大圆角(DESIGN.md 弹层规范)。
// T-27:焦点圈闭——打开时记住触发元素并聚焦面板,Shift/Tab 在首尾之间循环,关闭时归还焦点。
// N-W-4:aria-labelledby 绑定标题;body 滚动锁用计数栈管理,多弹层叠加时
// 只有最后一个卸载才恢复 overflow,先关的不会把后开的滚动锁一起清掉。
import { nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import LnIcon from './LnIcon.vue'

const props = defineProps<{
  modelValue: boolean
  title?: string
  width?: string
}>()

const emit = defineEmits<{ 'update:modelValue': [v: boolean] }>()

const panelRef = ref<HTMLElement | null>(null)
const titleId = `ln-modal-title-${++lnModalSeq}`
// 打开前的焦点持有者(按钮/链接等),关闭时归还,键盘用户不必重新 Tab 回原位。
let lastActive: HTMLElement | null = null

// body 滚动锁计数:持锁的组件卸载(onBeforeUnmount)时也要释放,
// 否则「开着弹层直接路由跳转」会永久锁死页面滚动。
let scrollLockHeld = false
function acquireScrollLock(): void {
  scrollLockHeld = true
  lnModalLockCount++
  if (lnModalLockCount === 1) document.body.style.overflow = 'hidden'
}
function releaseScrollLock(): void {
  if (!scrollLockHeld) return
  scrollLockHeld = false
  lnModalLockCount = Math.max(0, lnModalLockCount - 1)
  if (lnModalLockCount === 0) document.body.style.overflow = ''
}

function close() {
  emit('update:modelValue', false)
}

// 面板内可聚焦元素:button/a[href]/input/select/textarea 与 tabindex>=0 的可交互节点。
function focusablesOf(): HTMLElement[] {
  const panel = panelRef.value
  if (!panel) return []
  const sel = 'button:not(:disabled), a[href], input:not(:disabled), select:not(:disabled), textarea:not(:disabled), [tabindex]:not([tabindex="-1"])'
  return Array.from(panel.querySelectorAll<HTMLElement>(sel)).filter((el) => el.offsetParent !== null || el === document.activeElement)
}

function focusFirst() {
  const list = focusablesOf()
  // 优先标题区关闭按钮之外的第一输入;没有可聚焦节点时退到面板本身(保证键盘事件仍进面板)。
  const target = list[0] ?? panelRef.value
  target?.focus()
}

function onKey(e: KeyboardEvent) {
  if (!props.modelValue) return
  if (e.key === 'Escape') {
    close()
    return
  }
  // T-27 焦点圈闭:Tab 在面板首尾之间循环,不跑到遮罩背后的页面。
  if (e.key === 'Tab') {
    const list = focusablesOf()
    if (list.length === 0) {
      e.preventDefault()
      return
    }
    const first = list[0]
    const last = list[list.length - 1]
    const active = document.activeElement as HTMLElement | null
    if (e.shiftKey && (active === first || !panelRef.value?.contains(active))) {
      e.preventDefault()
      last.focus()
    } else if (!e.shiftKey && active === last) {
      e.preventDefault()
      first.focus()
    }
    return
  }
  // Enter = 确认:点一下底栏主按钮;按钮/多行文本自身聚焦时不代劳
  if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) {
    const target = e.target as HTMLElement | null
    if (target?.tagName === 'BUTTON' || target?.tagName === 'TEXTAREA') return
    const btn = panelRef.value?.querySelector<HTMLButtonElement>(
      '.ln-modal__foot .ln-btn--primary:not(:disabled), .ln-modal__foot .ln-btn--danger:not(:disabled)',
    )
    if (btn) {
      e.preventDefault()
      btn.click()
    }
  }
}

onMounted(() => window.addEventListener('keydown', onKey))
onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKey)
  releaseScrollLock()
})

watch(
  () => props.modelValue,
  (open) => {
    if (open) acquireScrollLock()
    else releaseScrollLock()
    if (open) {
      lastActive = document.activeElement as HTMLElement | null
      void nextTick(focusFirst)
    } else if (lastActive && document.contains(lastActive)) {
      // 归还焦点:避免键盘用户关闭后迷失在页面根部。
      lastActive.focus()
      lastActive = null
    }
  },
)
</script>

<template>
  <Teleport to="body">
    <Transition name="ln-modal">
      <div v-if="modelValue" class="ln-modal__mask" @click.self="close">
        <div ref="panelRef" class="ln-modal__panel" :style="{ maxWidth: width ?? '480px' }" role="dialog" aria-modal="true" :aria-labelledby="title ? titleId : undefined">
          <header v-if="title || $slots.header" class="ln-modal__head">
            <slot name="header">
              <h2 :id="titleId" class="ln-modal__title">{{ title }}</h2>
            </slot>
            <button class="ln-modal__close" type="button" title="关闭" @click="close">
              <LnIcon name="x" :size="18" />
            </button>
          </header>
          <div class="ln-modal__body">
            <slot />
          </div>
          <footer v-if="$slots.footer" class="ln-modal__foot">
            <slot name="footer" />
          </footer>
        </div>
      </div>
    </Transition>
  </Teleport>
</template>

<style scoped>
.ln-modal__mask {
  position: fixed;
  inset: 0;
  z-index: 1000;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: var(--sp-4);
  background: var(--l-ink); /* fallback: color-mix 不支持时 */
  background: var(--l-ink);  background: color-mix(in srgb, var(--l-ink) 72%, transparent);
  backdrop-filter: blur(2px);
}
.ln-modal__panel {
  width: 100%;
  max-height: min(86vh, 720px);
  display: flex;
  flex-direction: column;
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-xl);
  overflow: hidden;
}
.ln-modal__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: var(--sp-4) var(--sp-4) var(--sp-2);
}
.ln-modal__title { font-size: var(--fs-lg); }
.ln-modal__close {
  width: 32px;
  height: 32px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--radius-sm);
  color: var(--l-text-dim);
}
.ln-modal__close:hover { color: var(--l-text); background: var(--l-surface-high); }
.ln-modal__body {
  padding: var(--sp-2) var(--sp-4) var(--sp-4);
  overflow-y: auto;
}
.ln-modal__foot {
  display: flex;
  justify-content: flex-end;
  gap: var(--sp-2);
  padding: var(--sp-3) var(--sp-4) var(--sp-4);
  border-top: var(--stroke) solid var(--l-outline);
}

.ln-modal-enter-active, .ln-modal-leave-active { transition: opacity var(--dur) var(--ease); }
.ln-modal-enter-active .ln-modal__panel, .ln-modal-leave-active .ln-modal__panel {
  transition: transform var(--dur) var(--ease);
}
.ln-modal-enter-from, .ln-modal-leave-to { opacity: 0; }
.ln-modal-enter-from .ln-modal__panel, .ln-modal-leave-to .ln-modal__panel { transform: translateY(12px) scale(0.98); }
</style>
