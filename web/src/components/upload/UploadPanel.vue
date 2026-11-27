<script setup lang="ts">
// 上传中心面板(右下角):任务进度 / 速度 / 暂停恢复取消;收起后显示悬浮球。
import { computed } from 'vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import { fmtSize } from '@/lib/format'
import { fmtSpeed } from '@/lib/speedmeter'
import { useUploadStore } from '@/stores/upload'

const up = useUploadStore()

const totalProgress = computed(() => {
  const act = up.tasks.filter((t) => t.status === 'uploading' || t.status === 'paused')
  if (act.length === 0) return 0
  const done = act.reduce((acc, t) => acc + t.received, 0)
  const size = act.reduce((acc, t) => acc + t.size, 0)
  return size > 0 ? Math.round((done / size) * 100) : 0
})
</script>

<template>
  <Teleport to="body">
    <!-- 悬浮球 -->
    <button v-if="!up.panelOpen && up.tasks.length > 0" class="upfab" type="button" title="上传中心" @click="up.panelOpen = true">
      <LnIcon name="upload" :size="20" />
      <span v-if="up.hasActivity" class="upfab__badge">{{ up.activeTasks.length }}</span>
      <span v-else-if="up.errorCount > 0" class="upfab__badge upfab__badge--err">{{ up.errorCount }}</span>
    </button>

    <Transition name="up">
      <section v-if="up.panelOpen" class="uppanel" aria-label="上传中心">
        <header class="uppanel__head">
          <h3 class="uppanel__title">
            <LnIcon name="upload" :size="16" />
            上传中心
            <span v-if="totalProgress > 0" class="uppanel__pct">{{ totalProgress }}%</span>
          </h3>
          <div class="uppanel__head-actions">
            <button v-if="up.hasActivity" class="uppanel__op" type="button" title="全部暂停" @click="up.pauseAll()">
              <LnIcon name="pause" :size="15" />
            </button>
            <button class="uppanel__op" type="button" title="清除已完成" @click="up.clearFinished()">
              <LnIcon name="archive" :size="15" />
            </button>
            <button class="uppanel__op" type="button" title="收起" @click="up.panelOpen = false">
              <LnIcon name="x" :size="15" />
            </button>
          </div>
        </header>

        <div class="uppanel__list">
          <p v-if="up.tasks.length === 0" class="uppanel__empty">把文件拖到页面里,或点工具栏「上传」</p>
          <div v-for="t in up.tasks" :key="t.id" class="uptask">
            <div class="uptask__row">
              <span class="uptask__name" :title="t.name">{{ t.name }}</span>
              <span class="uptask__stat" :class="`uptask__stat--${t.status}`">
                <template v-if="t.status === 'uploading'">{{ fmtSize(t.received) }}/{{ fmtSize(t.size) }} · {{ fmtSpeed(t.speed) }}</template>
                <template v-else-if="t.status === 'pending'">等待中</template>
                <template v-else-if="t.status === 'paused'">已暂停 · {{ fmtSize(t.received) }}/{{ fmtSize(t.size) }}</template>
                <template v-else-if="t.status === 'done'">已完成</template>
                <template v-else-if="t.status === 'canceled'">已取消</template>
                <template v-else :title="t.error">失败:{{ t.error }}</template>
              </span>
            </div>
            <div class="uptask__bar">
              <div
                class="uptask__fill"
                :class="{ 'uptask__fill--err': t.status === 'error' }"
                :style="{ width: `${t.size > 0 ? Math.min(100, Math.round((t.received / t.size) * 100)) : t.status === 'done' ? 100 : 0}%` }"
              />
            </div>
            <div class="uptask__ops">
              <button v-if="t.status === 'uploading' || t.status === 'pending'" class="uptask__op" type="button" title="暂停" @click="up.pause(t.id)"><LnIcon name="pause" :size="14" /></button>
              <button v-if="t.status === 'paused' || t.status === 'error'" class="uptask__op" type="button" title="继续" @click="up.resume(t.id)"><LnIcon name="play" :size="14" /></button>
              <button v-if="t.status !== 'done' && t.status !== 'canceled'" class="uptask__op" type="button" title="取消" @click="up.cancel(t.id)"><LnIcon name="x" :size="14" /></button>
            </div>
          </div>
        </div>
      </section>
    </Transition>
  </Teleport>
</template>

<style scoped>
.upfab {
  position: fixed;
  right: var(--sp-4);
  bottom: var(--sp-4);
  z-index: 600;
  width: 52px;
  height: 52px;
  border-radius: 50%;
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--l-primary);
  color: var(--l-on-primary);
}
.upfab__badge {
  position: absolute;
  top: -4px;
  right: -4px;
  min-width: 20px;
  height: 20px;
  padding: 0 5px;
  border-radius: var(--radius-pill);
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  color: var(--l-text);
  font-size: var(--fs-xs);
  display: flex;
  align-items: center;
  justify-content: center;
}
.upfab__badge--err { color: var(--l-danger); border-color: var(--l-danger); }

.uppanel {
  position: fixed;
  right: var(--sp-4);
  bottom: var(--sp-4);
  z-index: 600;
  width: min(360px, 92vw);
  max-height: min(420px, 60vh);
  display: flex;
  flex-direction: column;
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
}
.uppanel__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: var(--sp-3) var(--sp-3) var(--sp-2);
}
.uppanel__title {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  font-size: var(--fs-md);
}
.uppanel__pct { color: var(--l-primary); font-size: var(--fs-sm); }
.uppanel__head-actions { display: flex; gap: var(--sp-1); }
.uppanel__op {
  width: 28px;
  height: 28px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--radius-sm);
  color: var(--l-text-dim);
}
.uppanel__op:hover { color: var(--l-text); background: var(--l-surface-high); }
.uppanel__list {
  overflow-y: auto;
  padding: 0 var(--sp-3) var(--sp-3);
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
}
.uppanel__empty {
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
  padding: var(--sp-3) 0;
}

.uptask {
  display: flex;
  flex-direction: column;
  gap: var(--sp-1);
  position: relative;
}
.uptask__row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-2);
}
.uptask__name {
  font-size: var(--fs-sm);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  min-width: 0;
  flex: 1;
}
.uptask__stat {
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  flex: none;
  max-width: 55%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.uptask__stat--error { color: var(--l-danger); }
.uptask__stat--done { color: var(--l-success); }
.uptask__bar {
  height: 4px;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  overflow: hidden;
}
.uptask__fill {
  height: 100%;
  border-radius: var(--radius-pill);
  background: var(--l-primary);
  transition: width var(--dur) var(--ease);
}
.uptask__fill--err { background: var(--l-danger); }
.uptask__ops {
  position: absolute;
  right: 0;
  bottom: 6px;
  display: flex;
  gap: var(--sp-1);
  opacity: 0;
  transition: opacity var(--dur-fast) var(--ease);
}
.uptask:hover .uptask__ops { opacity: 1; }
.uptask__op {
  width: 24px;
  height: 24px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--radius-sm);
  background: var(--l-surface-high);
  color: var(--l-text-dim);
}
.uptask__op:hover { color: var(--l-text); }

.up-enter-active, .up-leave-active { transition: all var(--dur) var(--ease); }
.up-enter-from, .up-leave-to { opacity: 0; transform: translateY(12px); }
</style>
