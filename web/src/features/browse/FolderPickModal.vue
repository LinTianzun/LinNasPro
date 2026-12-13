<script setup lang="ts">
// 虚拟路径文件夹选择器(移动/复制目标):先选存储库,再逐级进目录。
import { computed, ref, watch } from 'vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import { ls } from '@/api/modules/files'
import { useAppStore } from '@/stores/app'

const props = defineProps<{ open: boolean }>()
const emit = defineEmits<{ 'update:open': [v: boolean]; confirm: [vpath: string] }>()

const app = useAppStore()
const libId = ref('')
const libName = ref('')
const path = ref('')
const dirs = ref<{ name: string; vpath: string }[]>([])
const loading = ref(false)

watch(
  () => props.open,
  (open) => {
    if (open) {
      libId.value = ''
      path.value = ''
      dirs.value = []
    }
  },
)

async function pickLib(id: string, name: string) {
  libId.value = id
  libName.value = name
  path.value = `/${id}`
  await load()
}

async function load() {
  loading.value = true
  try {
    const r = await ls(path.value)
    dirs.value = r.entries.filter((e) => e.isDir).map((e) => ({ name: e.name, vpath: `${path.value}/${e.name}` }))
  } catch {
    dirs.value = []
  } finally {
    loading.value = false
  }
}

function enter(name: string) {
  path.value = `${path.value}/${name}`
  void load()
}

function up() {
  if (!path.value || path.value === `/${libId.value}`) return
  const i = path.value.lastIndexOf('/')
  path.value = i <= path.value.indexOf('/', 1) ? `/${libId.value}` : path.value.slice(0, i)
  void load()
}

const trail = computed(() => path.value.split('/').slice(2).join(' / '))
</script>

<template>
  <LnModal :model-value="open" title="选择目标目录" width="520px" @update:model-value="emit('update:open', $event)">
    <div v-if="!libId" class="fp__libs">
      <p class="fp__hint">选择目标存储库</p>
      <button
        v-for="l in app.enabledLibs"
        :key="l.id"
        class="fp__lib"
        type="button"
        :disabled="l.readOnly"
        :data-testid="`fp-lib-${l.id}`"
        @click="pickLib(l.id, l.name)"
      >
        <LnIcon name="drive" :size="17" />
        <span>{{ l.name }}</span>
        <span v-if="l.readOnly" class="fp__ro">只读</span>
      </button>
    </div>
    <div v-else class="fp__nav">
      <div class="fp__bar">
        <LnBtn variant="tonal" size="sm" icon="chevron-left" @click="up">上一级</LnBtn>
        <span class="fp__path" :title="path">{{ libName }}<template v-if="trail"> / {{ trail }}</template></span>
      </div>
      <div class="fp__dirs">
        <LnSpinner v-if="loading" />
        <p v-else-if="dirs.length === 0" class="fp__hint">没有子目录</p>
        <button v-for="d in dirs" :key="d.vpath" class="fp__dir" type="button" @click="enter(d.name)">
          <LnIcon name="folder" :size="17" />
          <span>{{ d.name }}</span>
        </button>
      </div>
    </div>
    <template #footer>
      <LnBtn variant="ghost" @click="emit('update:open', false)">取消</LnBtn>
      <LnBtn variant="primary" :disabled="!libId" data-testid="fp-confirm" @click="emit('confirm', path)">就选这个目录</LnBtn>
    </template>
  </LnModal>
</template>

<style scoped>
.fp__hint {
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
}
.fp__libs {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
}
.fp__lib {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  min-height: var(--touch-target);
  padding: 0 var(--sp-3);
  border-radius: var(--radius-md);
  background: var(--l-surface-high);
  border: var(--stroke) solid var(--l-outline);
  font-size: var(--fs-md);
  color: var(--l-text);
}
.fp__lib:hover:not(:disabled) { border-color: var(--l-primary); }
.fp__lib:disabled { opacity: 0.5; }
.fp__ro {
  margin-left: auto;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-pill);
  padding: 1px 8px;
}
.fp__bar {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  margin-bottom: var(--sp-3);
}
.fp__path {
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.fp__dirs {
  display: flex;
  flex-direction: column;
  gap: 2px;
  max-height: 320px;
  overflow-y: auto;
}
.fp__dir {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  min-height: var(--touch-target);
  padding: 0 var(--sp-3);
  border-radius: var(--radius-md);
  color: var(--l-text);
  font-size: var(--fs-sm);
}
.fp__dir:hover { background: var(--l-surface-high); }
.fp__dir svg { color: var(--l-primary); flex: none; }
</style>
