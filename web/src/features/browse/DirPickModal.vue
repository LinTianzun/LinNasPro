<script setup lang="ts">
// 服务器绝对路径目录选择器(添加存储库用):盘符 → 逐级进目录。
import { ref, watch } from 'vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import { fsDirs, type FsDirsResult, type FsDrive } from '@/api/modules/files'
import { fmtSize } from '@/lib/format'

const props = defineProps<{ open: boolean }>()
const emit = defineEmits<{ 'update:open': [v: boolean]; confirm: [absPath: string] }>()

const path = ref('')
const parent = ref('')
const dirs = ref<{ name: string; path: string }[]>([])
const drives = ref<FsDrive[]>([])
const loading = ref(false)

watch(
  () => props.open,
  (open) => {
    if (open) {
      path.value = ''
      parent.value = ''
      dirs.value = []
      void load('')
    }
  },
)

async function load(p: string) {
  loading.value = true
  try {
    const r: FsDirsResult = await fsDirs(p)
    path.value = r.path
    parent.value = r.parent
    dirs.value = r.dirs
    drives.value = r.drives ?? []
  } catch {
    dirs.value = []
  } finally {
    loading.value = false
  }
}

function goDrive(d: FsDrive) {
  void load(d.letter)
}

const DRIVE_TYPE: Record<string, string> = {
  fixed: '本地磁盘',
  removable: '可移动',
  network: '网络',
  ramdisk: '内存盘',
}

function driveFree(d: FsDrive): string {
  if (typeof d.freeMB !== 'number' || d.freeMB <= 0) return ''
  return `可用 ${fmtSize(d.freeMB * 1024 * 1024)}`
}
</script>

<template>
  <LnModal :model-value="open" title="选择服务器目录" width="560px" @update:model-value="emit('update:open', $event)">
    <div class="dp">
      <div class="dp__bar">
        <LnBtn v-if="parent" variant="tonal" size="sm" icon="chevron-left" @click="load(parent)">上一级</LnBtn>
        <span class="dp__path" :title="path">{{ path || '选择磁盘' }}</span>
      </div>

      <div v-if="!path && drives.length" class="dp__drives">
        <button v-for="d in drives" :key="d.letter" class="dp__drive" type="button" @click="goDrive(d)">
          <LnIcon name="drive" :size="17" />
          <span class="dp__drive-body">
            <span class="dp__drive-name">{{ d.letter }}</span>
            <span class="dp__drive-meta">{{ DRIVE_TYPE[d.type ?? ''] ?? '磁盘' }}{{ driveFree(d) ? ` · ${driveFree(d)}` : '' }}</span>
          </span>
        </button>
      </div>

      <div class="dp__dirs">
        <LnSpinner v-if="loading" />
        <p v-else-if="dirs.length === 0" class="dp__hint">{{ path ? '没有子目录' : '请选择磁盘' }}</p>
        <button v-for="d in dirs" :key="d.path" class="dp__dir" type="button" @click="load(d.path)">
          <LnIcon name="folder" :size="17" />
          <span>{{ d.name }}</span>
        </button>
      </div>
    </div>
    <template #footer>
      <LnBtn variant="ghost" @click="emit('update:open', false)">取消</LnBtn>
      <LnBtn variant="primary" :disabled="!path" @click="emit('confirm', path)">就选这个目录</LnBtn>
    </template>
  </LnModal>
</template>

<style scoped>
.dp__bar {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  margin-bottom: var(--sp-3);
}
.dp__path {
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  direction: rtl;
  text-align: left;
}
.dp__drives {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(168px, 1fr));
  gap: var(--sp-2);
  margin-bottom: var(--sp-3);
}
.dp__drive {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  min-height: 54px;
  padding: var(--sp-2) var(--sp-3);
  border-radius: var(--radius-md);
  background: var(--l-surface-high);
  border: var(--stroke) solid var(--l-outline);
  color: var(--l-text);
  font-size: var(--fs-md);
  text-align: left;
}
.dp__drive:hover { border-color: var(--l-primary); }
.dp__drive svg { color: var(--l-primary); flex: none; }
.dp__drive-body { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.dp__drive-name { font-weight: 600; }
.dp__drive-meta {
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.dp__dirs {
  display: flex;
  flex-direction: column;
  gap: 2px;
  max-height: 340px;
  overflow-y: auto;
}
.dp__dir {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  min-height: var(--touch-target);
  padding: 0 var(--sp-3);
  border-radius: var(--radius-md);
  color: var(--l-text);
  font-size: var(--fs-sm);
}
.dp__dir:hover { background: var(--l-surface-high); }
.dp__dir svg { color: var(--l-primary); flex: none; }
.dp__hint {
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
}
</style>
