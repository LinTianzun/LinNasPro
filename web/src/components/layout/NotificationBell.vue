<script setup lang="ts">
// 通知中心:顶栏铃铛 + 聚合面板(上传 / 备份 / 索引 / 磁盘告警)。
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import LnIcon from '@/components/ui/LnIcon.vue'
import { useAppStore } from '@/stores/app'
import { fmtTime } from '@/lib/format'
import type { NotificationItem } from '@/api/modules/system'

const app = useAppStore()
const router = useRouter()
const open = ref(false)
const wrap = ref<HTMLElement | null>(null)

const items = computed(() => {
  const rank: Record<string, number> = { error: 0, warn: 1, info: 2, success: 3 }
  return [...app.notifications]
    .filter((it) => it.active)
    .sort((a, b) => (rank[a.level] ?? 9) - (rank[b.level] ?? 9) || b.time - a.time)
    .slice(0, 20)
})

function closeOnOutside(e: MouseEvent) {
  if (open.value && wrap.value && !wrap.value.contains(e.target as Node)) open.value = false
}
onMounted(() => {
  document.addEventListener('click', closeOnOutside)
  void app.refreshNotifications()
})
onBeforeUnmount(() => document.removeEventListener('click', closeOnOutside))

function toggle() {
  open.value = !open.value
  // 复用 store 的 in-flight 去重:连续点开不再各打一次请求。
  // 后台可见性变化时会自行补刷,这里不必 force。
  if (open.value) void app.refreshNotifications()
}

function go(it: NotificationItem) {
  open.value = false
  if (it.link) void router.push(it.link)
}

function levelIcon(level: string): string {
  if (level === 'error' || level === 'warn') return 'alert'
  if (level === 'success') return 'check'
  return 'info'
}
</script>

<template>
  <div ref="wrap" class="bell">
    <button class="bell__btn" type="button" title="通知中心" @click="toggle">
      <LnIcon name="bell" :size="18" />
      <span v-if="app.notifyUnread > 0" class="bell__badge">{{ app.notifyUnread > 99 ? '99+' : app.notifyUnread }}</span>
    </button>

    <Transition name="pop">
      <div v-if="open" class="bell__panel">
        <div class="bell__head">
          <span class="bell__title">通知中心</span>
          <button class="bell__link" type="button" :disabled="app.notifyUnread === 0" @click="app.ackAllNotifications()">
            全部已读
          </button>
        </div>

        <div class="bell__list">
          <button
            v-for="it in items"
            :key="it.id"
            class="bell__item"
            :class="`bell__item--${it.level}`"
            type="button"
            @click="go(it)"
          >
            <span class="bell__ic"><LnIcon :name="levelIcon(it.level)" :size="15" /></span>
            <span class="bell__body">
              <span class="bell__name">{{ it.title }}</span>
              <span v-if="it.detail" class="bell__detail">{{ it.detail }}</span>
              <span class="bell__meta">{{ fmtTime(it.time) }}</span>
            </span>
          </button>
          <p v-if="items.length === 0" class="bell__empty">暂无通知</p>
        </div>

        <div class="bell__foot">
          <button class="bell__link" type="button" @click="app.refreshNotifications(true)">刷新</button>
          <button class="bell__link" type="button" @click="open = false; router.push('/storage')">存储与备份</button>
        </div>
      </div>
    </Transition>
  </div>
</template>

<style scoped>
.bell { position: relative; }
/* 与顶栏纯图标组保持同一命中区:34×34 / 圆角 10 / 图标 18 */
.bell__btn {
  position: relative;
  width: 34px;
  height: 34px;
  flex: none;
  padding: 0;
  display: grid;
  place-items: center;
  border-radius: 10px;
  color: var(--l-text-dim);
  transition: background-color var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
.bell__btn:hover { background: var(--l-surface-high); color: var(--l-text); }
/* 未读点贴着新命中区的右上角,不再往内缩 */
.bell__badge {
  position: absolute;
  top: 0;
  right: 0;
  min-width: 15px;
  height: 15px;
  padding: 0 4px;
  border-radius: var(--radius-pill);
  background: var(--l-danger);
  color: #fff;
  font-size: 9.5px;
  font-weight: 700;
  line-height: 15px;
  text-align: center;
  letter-spacing: 0;
}
.bell__panel {
  position: absolute;
  top: calc(100% + 12px);
  right: 0;
  width: 340px;
  max-width: calc(100vw - 24px);
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  z-index: 200;
  overflow: hidden;
}
.bell__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: var(--sp-2) var(--sp-3);
  border-bottom: var(--stroke) solid var(--l-outline);
}
.bell__title { font-size: var(--fs-sm); font-weight: 600; }
.bell__link {
  font-size: var(--fs-caption);
  color: var(--l-primary);
  padding: 2px 4px;
}
.bell__link:disabled { color: var(--l-text-dim); }
.bell__list { max-height: 360px; overflow-y: auto; padding: var(--sp-1); }
.bell__item {
  display: flex;
  gap: var(--sp-2);
  width: 100%;
  text-align: left;
  padding: var(--sp-2);
  border-radius: var(--radius-sm);
}
.bell__item:hover { background: var(--l-surface-high); }
.bell__ic { flex: none; margin-top: 2px; color: var(--l-text-dim); }
.bell__item--warn .bell__ic { color: var(--l-amber); }
.bell__item--error .bell__ic { color: var(--l-danger); }
.bell__item--success .bell__ic { color: var(--l-success); }
.bell__body { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.bell__name { font-size: var(--fs-sm); color: var(--l-text); }
.bell__detail { font-size: var(--fs-caption); color: var(--l-text-dim); word-break: break-all; }
.bell__meta { font-size: var(--fs-xs); color: var(--l-text-dim); opacity: 0.8; }
.bell__empty { padding: var(--sp-5); text-align: center; color: var(--l-text-dim); font-size: var(--fs-sm); }
.bell__foot {
  display: flex;
  justify-content: space-between;
  padding: var(--sp-2) var(--sp-3);
  border-top: var(--stroke) solid var(--l-outline);
}
.pop-enter-active, .pop-leave-active { transition: opacity var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease); }
.pop-enter-from, .pop-leave-to { opacity: 0; transform: translateY(-4px); }
</style>
