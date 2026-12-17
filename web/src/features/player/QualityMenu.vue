<script setup lang="ts">
// 清晰度菜单(T04):列出服务端下发的可用档位,显示服务端 note;
// 切档只 emit 新 src,由 PlayerModal 替换 <video src> 并在 loadedmetadata 后 seek 回原位置。
// 不在这里碰播放进度/历史记录,也不调用 persistProgress / shouldClear 一类逻辑。
import { computed, onMounted, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import { ApiError } from '@/api/client'
import { qualityActivate, type PublicQualityProfile } from '@/api/modules/quality'
import { buildStreamSrc } from '@/lib/qualityFilters'
import { useQualityStore } from '@/stores/quality'
import { toast } from '@/stores/toast'

const props = defineProps<{ vpath: string; switching?: boolean }>()
const emit = defineEmits<{
  select: [payload: { profileId: string; src: string }]
  close: []
}>()

const quality = useQualityStore()
const busy = ref(false)
const pendingId = ref('')

/** 原画档的兜底条目:列表还没加载 / 加载失败 / 服务端没下发 original 时仍可留在原画。 */
const FALLBACK_ORIGINAL: PublicQualityProfile = {
  id: 'original',
  label: '原画',
  clarity: { mode: 'direct' },
  superRes: { mode: 'off' },
  burnEnabled: false,
  note: '原画:不转码,保持源文件画质',
  available: true,
}

const entries = computed<PublicQualityProfile[]>(() => {
  const list = quality.profiles.slice()
  if (!list.some((p) => p.id === 'original')) list.unshift(FALLBACK_ORIGINAL)
  return list
})

/** 服务端 note:当前档位优先,没有则回落到原画说明。 */
const noteText = computed(() => quality.currentNote || FALLBACK_ORIGINAL.note)

function clarityText(p: PublicQualityProfile): string {
  if (p.clarity.mode === 'direct') return '原画直出'
  const h = p.clarity.maxHeight
  return h ? `转码 ≤${h}p` : '转码'
}

onMounted(() => {
  // 每次打开菜单刷新一次可用性(档位被禁用/删除后及时从菜单消失);失败时保留旧列表。
  void quality.load()
})

async function pick(p: PublicQualityProfile) {
  if (busy.value || props.switching || p.available === false) return
  if (p.id === quality.currentProfileId) {
    emit('close')
    return
  }
  // 切集/关窗后旧请求返回时不得作用到新的一集。
  const vpathAtStart = props.vpath
  busy.value = true
  pendingId.value = p.id
  try {
    const r = await qualityActivate(props.vpath, p.id, 'pc')
    if (props.vpath !== vpathAtStart) return
    if (r.available === false || !r.url) {
      toast(r.note || '该清晰度档位当前不可用', 'err')
      await quality.load()
      return
    }
    // 服务端返回的 url 为准(original 可不带 profile);缺失时按契约本地拼一个兜底。
    const src = r.url || buildStreamSrc(props.vpath, p.id)
    emit('select', { profileId: p.id, src })
  } catch (e) {
    const code = e instanceof ApiError ? e.code : ''
    if (code === 'profile_not_found' || code === 'profile_disabled' || code === 'profile_not_applicable') {
      toast('该清晰度档位已不可用,已刷新可用列表', 'err')
      await quality.load()
    } else {
      toast(e instanceof Error ? e.message : '切换清晰度失败', 'err')
    }
  } finally {
    busy.value = false
    pendingId.value = ''
  }
}
</script>

<template>
  <div class="pl__menu pl__menu--quality qm" data-testid="quality-menu" @click.stop>
    <div class="qm__head">清晰度</div>
    <div v-if="props.switching" class="qm__hint">正在切换清晰度…</div>
    <div v-else-if="quality.loading && !quality.loaded" class="qm__hint">正在读取可用档位…</div>
    <div v-else-if="quality.error && !quality.loaded" class="qm__hint">档位读取失败,当前按原画播放</div>
    <LnBtn
      v-for="p in entries"
      :key="p.id"
      variant="ghost"
      size="sm"
      block
      class="qm__item"
      :class="{ 'qm__item--on': p.id === quality.currentProfileId, 'qm__item--off': p.available === false }"
      :icon="p.id === quality.currentProfileId ? 'check' : ''"
      :loading="busy && pendingId === p.id"
      :disabled="p.available === false || busy || props.switching"
      :data-testid="`quality-option-${p.id}`"
      @click="pick(p)"
    >
      <span class="qm__main">
        <span class="qm__label">{{ p.label }}</span>
        <span class="qm__tag">{{ clarityText(p) }}</span>
        <span v-if="p.available === false" class="qm__reason">{{ p.reason || '当前不可用' }}</span>
      </span>
    </LnBtn>
    <div class="qm__note" data-testid="quality-note">{{ noteText }}</div>
  </div>
</template>

<style scoped>
.qm {
  min-width: 208px;
  max-width: min(288px, 86vw);
}

.qm__head {
  padding: 6px var(--sp-2);
  font-size: var(--fs-xs);
  color: #9aa4b2;
}

.qm__hint {
  padding: 4px var(--sp-2);
  font-size: var(--fs-xs);
  color: #9aa4b2;
}

/* 覆盖 LnBtn 的默认观感,贴合播放器暗色浮层;根按钮继承父级 scope,故此处可用 scoped 命中。 */
.qm .qm__item.ln-btn {
  justify-content: flex-start;
  min-height: var(--icon-hit-sm);
  padding: 0 var(--sp-2);
  border-radius: var(--radius-sm);
  border-color: transparent;
  background: transparent;
  color: #ddd;
  font-size: var(--fs-sm);
  white-space: normal;
}

.qm .qm__item.ln-btn:hover:not(:disabled) {
  background: rgba(255, 255, 255, 0.08);
  transform: none;
  box-shadow: none;
  filter: none;
}

.qm .qm__item.ln-btn::after {
  display: none;
}

.qm .qm__item.ln-btn:disabled {
  opacity: 0.55;
}

.qm .qm__item--on.ln-btn {
  color: #6ea8fe;
}

.qm .qm__item :deep(.ln-btn__text) {
  flex: 1;
  min-width: 0;
}

.qm__main {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 2px;
  width: 100%;
  padding: 4px 0;
  text-align: left;
}

.qm__label {
  font-size: var(--fs-sm);
  line-height: 1.3;
}

.qm__tag {
  font-size: var(--fs-xs);
  color: #8b95a5;
}

.qm__reason {
  font-size: var(--fs-xs);
  color: #d98282;
}

.qm__note {
  margin-top: 2px;
  padding: 6px var(--sp-2) var(--sp-1);
  border-top: var(--stroke) solid #2a323e;
  font-size: var(--fs-xs);
  line-height: 1.5;
  color: #9aa4b2;
  white-space: normal;
}
</style>
