<script setup lang="ts">
// 收集箱卡片:状态 / 链接 / 收集进度 / 有效期 / 快捷操作(编辑、二维码、删除)。
import { computed } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import type { InboxItem } from '@/api/modules/inbox'
import { expiryText, isExpiredAt } from './inboxUi'

const props = defineProps<{
  item: InboxItem
  target: string
  nowMs: number
  active?: boolean
}>()
const emit = defineEmits<{
  filter: []
  copy: []
  edit: []
  qr: []
  remove: []
}>()

const expired = computed(() => isExpiredAt(props.item.expiresAt, props.nowMs))
const disabled = computed(() => !!props.item.disabled)
const pendingCount = computed(() => props.item.pending?.length ?? 0)
const stateText = computed(() => (disabled.value ? '已停用' : expired.value ? '已过期' : '收集中'))
const stateCls = computed(() => (disabled.value ? 'off' : expired.value ? 'dead' : 'ok'))
const progressPct = computed(() => {
  const max = props.item.maxFiles || 0
  if (max <= 0) return 0
  return Math.min(100, Math.round(((props.item.received || 0) / max) * 100))
})
const sharePath = computed(() => `/c/${props.item.id}`)
const extText = computed(() => {
  const exts = props.item.allowedExts ?? []
  if (!exts.length) return '不限格式'
  return exts.length > 4 ? `${exts.slice(0, 4).join(' / ')} +${exts.length - 4}` : exts.join(' / ')
})
</script>

<template>
  <article
    class="ibcard"
    :class="{ on: active, dead: expired || disabled }"
    role="button"
    tabindex="0"
    :title="active ? '点击取消只看此收集箱' : '点击只看此收集箱的收件'"
    @click="emit('filter')"
    @keydown.enter.prevent="emit('filter')"
  >
    <div class="ibcard__top">
      <span class="ibcard__ic"><LnIcon name="upload" :size="18" /></span>
      <div class="ibcard__titles">
        <div class="ibcard__name-row">
          <b class="ibcard__name" :title="item.name">{{ item.name }}</b>
          <span class="ibcard__state" :class="stateCls">{{ stateText }}</span>
          <span v-if="pendingCount > 0 && !disabled" class="ibcard__pend">{{ pendingCount }} 待审核</span>
        </div>
        <span class="ibcard__target" :title="item.targetVpath">
          <LnIcon name="folder" :size="12" />{{ target }}
        </span>
      </div>
      <LnBtn
        class="ibcard__ico"
        size="sm"
        variant="ghost"
        icon="qr"
        title="显示二维码"
        aria-label="显示二维码"
        @click.stop="emit('qr')"
      />
    </div>

    <p v-if="item.description" class="ibcard__desc" :title="item.description">{{ item.description }}</p>
    <p v-else class="ibcard__desc ibcard__desc--empty">未填写说明</p>

    <div class="ibcard__link" :title="'点击复制收集链接'" @click.stop="emit('copy')">
      <LnIcon name="link" :size="13" />
      <code class="ibcard__url">{{ sharePath }}</code>
      <span class="ibcard__ic-btn" title="复制链接"><LnIcon name="copy" :size="13" /></span>
      <a
        class="ibcard__ic-btn"
        :href="sharePath"
        target="_blank"
        rel="noopener"
        title="打开收集页"
        aria-label="打开收集页"
        @click.stop
      ><LnIcon name="external" :size="13" /></a>
    </div>

    <div class="ibcard__prog">
      <div class="ibcard__prog-row">
        <span>
          已收集 <b>{{ item.received || 0 }}</b>
          <template v-if="item.maxFiles > 0"> / {{ item.maxFiles }} 个</template>
          <template v-else> 个 · 数量不限</template>
          <span class="ibcard__dot">·</span>单文件 ≤ {{ item.maxFileMb || '不限' }} MB
        </span>
        <span v-if="item.maxFiles > 0" class="ibcard__pct">{{ progressPct }}%</span>
      </div>
      <div v-if="item.maxFiles > 0" class="ibcard__bar">
        <i :style="{ width: progressPct + '%' }" />
      </div>
    </div>

    <div class="ibcard__tags">
      <span class="ibcard__tag"><LnIcon name="file" :size="11" />{{ extText }}</span>
      <span v-if="item.autoApprove" class="ibcard__tag ibcard__tag--auto"><LnIcon name="check" :size="11" />自动归档</span>
      <span v-if="item.hasPassword" class="ibcard__tag"><LnIcon name="lock" :size="11" />需提取码</span>
    </div>

    <div class="ibcard__foot">
      <span class="ibcard__exp" :class="{ bad: expired && !disabled }">
        <LnIcon name="refresh" :size="12" />{{ disabled ? '已停用 · ' : '' }}{{ expiryText(item.expiresAt, nowMs) }}
      </span>
      <div class="ibcard__ops">
        <LnBtn class="ibcard__ico" size="sm" variant="ghost" icon="edit" title="编辑收集箱" aria-label="编辑收集箱" @click.stop="emit('edit')" />
        <LnBtn class="ibcard__ico" size="sm" variant="ghost" icon="trash" title="删除收集箱" aria-label="删除收集箱" @click.stop="emit('remove')" />
      </div>
    </div>
  </article>
</template>

<style scoped>
.ibcard {
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
  min-width: 0;
  padding: var(--sp-4);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  background: var(--l-surface);
  cursor: pointer;
  transition: transform var(--dur-fast) var(--ease), border-color var(--dur-fast) var(--ease), box-shadow var(--dur-fast) var(--ease);
}
.ibcard:hover {
  transform: translateY(-2px);
  border-color: var(--l-primary);  border-color: color-mix(in srgb, var(--l-primary) 45%, var(--l-outline));
  box-shadow: var(--sh-2);
}
.ibcard:focus-visible { outline: 2px solid var(--l-primary); outline-offset: 2px; }
.ibcard.on {
  border-color: var(--l-primary);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 4%, var(--l-surface));
  box-shadow: var(--sh-2);
}
.ibcard.dead { opacity: 0.86; }
.ibcard__top { display: flex; align-items: flex-start; gap: var(--sp-3); min-width: 0; }
.ibcard__ic {
  display: grid; place-items: center; flex: none;
  width: 38px; height: 38px; border-radius: var(--radius-md);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 12%, var(--l-surface));
  color: var(--l-primary);
}
.ibcard__titles { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 3px; }
.ibcard__name-row { display: flex; align-items: center; gap: 6px; min-width: 0; flex-wrap: wrap; }
.ibcard__name { font-size: var(--fs-md); font-weight: var(--fw-semibold); color: var(--l-text); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; max-width: 100%; }
.ibcard__state { flex: none; padding: 1px 7px; border-radius: var(--radius-pill); font-size: var(--fs-caption); font-weight: var(--fw-medium); }
.ibcard__state.ok { background: var(--l-success); background: color-mix(in srgb, var(--l-success) 14%, transparent); color: var(--l-success); }
.ibcard__state.dead { background: var(--l-danger); background: color-mix(in srgb, var(--l-danger) 14%, transparent); color: var(--l-danger); }
.ibcard__state.off { background: var(--l-surface-high); color: var(--l-text-dim); }
.ibcard__pend { flex: none; padding: 1px 7px; border-radius: var(--radius-pill); font-size: var(--fs-caption); font-weight: var(--fw-semibold); background: var(--l-amber); background: color-mix(in srgb, var(--l-amber) 18%, transparent); color: var(--l-amber); }
.ibcard__target { display: inline-flex; align-items: center; gap: 4px; min-width: 0; font-size: var(--fs-caption); color: var(--l-text-dim); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.ibcard__desc {
  margin: 0; min-height: 2.8em; font-size: var(--fs-sm); line-height: 1.55; color: var(--l-text-dim);
  display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden;
}
.ibcard__desc--empty { opacity: 0.55; font-style: italic; }
.ibcard__link {
  display: flex; align-items: center; gap: 6px; min-width: 0;
  height: 32px; padding: 0 var(--sp-2) 0 var(--sp-3);
  border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md);
  background: var(--l-surface-high); color: var(--l-text-dim);
  transition: border-color var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
.ibcard__link:hover { border-color: var(--l-primary); color: var(--l-primary); }
.ibcard__url { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: var(--fs-caption); font-family: ui-monospace, SFMono-Regular, Menlo, monospace; color: var(--l-text); }
.ibcard__ic-btn { display: grid; place-items: center; width: 24px; height: 24px; border-radius: var(--radius-sm); color: var(--l-text-dim); text-decoration: none; }
.ibcard__ic-btn:hover { background: var(--l-surface); color: var(--l-primary); }
.ibcard__prog { display: flex; flex-direction: column; gap: 6px; }
.ibcard__prog-row { display: flex; align-items: center; justify-content: space-between; gap: var(--sp-2); font-size: var(--fs-caption); color: var(--l-text-dim); }
.ibcard__prog-row b { color: var(--l-text); font-weight: var(--fw-semibold); }
.ibcard__dot { margin: 0 4px; opacity: 0.5; }
.ibcard__pct { flex: none; color: var(--l-primary); font-weight: var(--fw-semibold); }
.ibcard__bar { height: 6px; border-radius: var(--radius-pill); background: var(--l-text); background: color-mix(in srgb, var(--l-text) 8%, transparent); overflow: hidden; }
.ibcard__bar i { display: block; height: 100%; border-radius: var(--radius-pill); background: var(--l-primary); background: linear-gradient(90deg, var(--l-primary), color-mix(in srgb, var(--l-primary) 60%, var(--l-success))); transition: width var(--dur-slow) var(--ease); }
.ibcard__tags { display: flex; flex-wrap: wrap; gap: 6px; }
.ibcard__tag { display: inline-flex; align-items: center; gap: 4px; max-width: 100%; padding: 2px 7px; border-radius: var(--radius-xs); background: var(--l-surface-high); color: var(--l-text-dim); font-size: var(--fs-caption); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.ibcard__tag--auto { background: var(--l-success); background: color-mix(in srgb, var(--l-success) 12%, transparent); color: var(--l-success); }
.ibcard__foot { display: flex; align-items: center; justify-content: space-between; gap: var(--sp-2); margin-top: auto; padding-top: var(--sp-2); border-top: var(--stroke) solid var(--l-outline); }
.ibcard__exp { display: inline-flex; align-items: center; gap: 4px; font-size: var(--fs-caption); color: var(--l-text-dim); }
.ibcard__exp.bad { color: var(--l-danger); }
.ibcard__ops { display: flex; align-items: center; gap: 2px; }
.ibcard__ico { width: 30px; min-height: var(--icon-hit-sm); padding: 0; border-radius: var(--radius-sm); flex: none; }
</style>