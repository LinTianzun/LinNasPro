<script setup lang="ts">
// 清晰度菜单(T04):列出服务端下发的可用档位,显示服务端 label / note;
// 档位叫什么、为什么不可用都只来自服务端——这里不硬编码任何档位译名,
// 服务端没给(列表未加载 / 加载失败 / 某档位缺文案)时回退档位 id 本身。
// 切档只 emit 新 src,由 PlayerModal 替换 <video src> 并在 loadedmetadata 后 seek 回原位置。
// 不在这里碰播放进度/历史记录,也不调用 persistProgress / shouldClear 一类逻辑。
import { computed, onMounted, ref } from 'vue'
import LnIcon from '@/components/ui/LnIcon.vue'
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

/** 只列出清晰度档位:服务端标为 filter 的纯滤镜档(含 preset-* / filter-*)归滤镜面板。 */
const entries = computed<PublicQualityProfile[]>(() => {
  return quality.clarityProfiles.slice()
})

/** 当前实际生效的清晰度档位;正在播纯滤镜档时回落到档位列表里代表源画质的档位。 */
const activeClarityId = computed(() => quality.currentClarityProfileId)

/** 档位展示名:服务端 label,缺省回退 id(与 store.currentLabel 口径一致)。 */
function labelText(p: PublicQualityProfile): string {
  return (p.label ?? '').trim() || p.id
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
      // 不可用原因以服务端 note 为准;没给就退到错误码/HTTP 状态,不自己编文案。
      toast(r.note || 'profile_unavailable', 'err')
      await quality.load()
      return
    }
    // 服务端返回的 url 为准(original 可不带 profile);缺失时按契约本地拼一个兜底。
    const src = r.url || buildStreamSrc(props.vpath, p.id)
    emit('select', { profileId: p.id, src })
  } catch (e) {
    const code = e instanceof ApiError ? e.code : ''
    if (code) {
      // 服务端错误码本身就是「为什么不可用」的唯一来源(中文提示以服务端 message 为准)。
      toast(e instanceof Error && e.message ? e.message : code, 'err')
      await quality.load()
    } else {
      toast(e instanceof Error ? e.message : 'quality_switch_failed', 'err')
    }
  } finally {
    busy.value = false
    pendingId.value = ''
  }
}
</script>

<template>
  <div class="pl__menu pl__menu--quality qm" data-testid="quality-menu" @click.stop>
    <div class="qm__head">
      <span class="qm__title">清晰度</span>
      <span class="qm__current">当前 · {{ quality.currentLabel }}</span>
    </div>
    <div v-if="props.switching" class="qm__hint">正在切换清晰度…</div>
    <div v-else-if="quality.loading && !quality.loaded" class="qm__hint">正在读取可用档位…</div>
    <!-- 档位被管理员停用/删除时 store 会把 currentProfileId 归回 original,展示名仍取服务端 label -->
    <div v-else-if="quality.error && !quality.loaded" class="qm__hint">
      档位读取失败,当前按「{{ quality.currentLabel }}」播放
    </div>
    <div v-else class="qm__grid" role="listbox" aria-label="清晰度档位">
      <button
        v-for="p in entries"
        :key="p.id"
        type="button"
        role="option"
        class="qm__card"
        :class="{
          'qm__card--on': p.id === activeClarityId,
          'qm__card--off': p.available === false,
        }"
        :aria-selected="p.id === activeClarityId"
        :aria-disabled="p.available === false || busy || props.switching"
        :disabled="p.available === false || busy || props.switching"
        :data-testid="`quality-option-${p.id}`"
        @click="pick(p)"
      >
        <span class="qm__card-top">
          <span class="qm__label">{{ labelText(p) }}</span>
          <span v-if="busy && pendingId === p.id" class="qm__state">切换中…</span>
          <LnIcon v-else-if="p.id === activeClarityId" name="check" :size="15" class="qm__check" />
        </span>
        <span v-if="p.note" class="qm__tag">{{ p.note }}</span>
        <span v-if="p.available === false && p.reason" class="qm__reason">{{ p.reason }}</span>
      </button>
    </div>
    <div v-if="quality.currentNote" class="qm__note" data-testid="quality-note">{{ quality.currentNote }}</div>
  </div>
</template>

<style scoped>
.qm {
  width: min(360px, 92vw);
  max-width: 92vw;
  padding: var(--sp-2);
  background: linear-gradient(180deg, rgba(26, 31, 40, 0.98), rgba(15, 18, 24, 0.98));
  border: 1px solid #2c3442;
  box-shadow: var(--sh-3);
}

.qm__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-2);
  padding: 2px 4px 8px;
  border-bottom: 1px solid #262e3b;
}

.qm__title {
  font-size: var(--fs-sm);
  font-weight: 700;
  color: #f0f4fa;
}

.qm__current {
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  background: rgba(110, 168, 254, 0.16);
  color: #9fc2fe;
  font-size: var(--fs-xs);
  max-width: 60%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.qm__hint {
  padding: 10px 4px 4px;
  font-size: var(--fs-xs);
  color: #9aa4b2;
}

.qm__grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
  max-height: min(56vh, 380px);
  overflow-y: auto;
  padding: 10px 2px 4px;
}

.qm__card {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 3px;
  min-width: 0;
  min-height: 58px;
  padding: 9px 10px;
  border-radius: var(--radius-md);
  border: 1px solid #2b3340;
  background: rgba(255, 255, 255, 0.04);
  color: #e6ebf2;
  text-align: left;
  cursor: pointer;
  transition: border-color 0.12s ease, background 0.12s ease;
}

.qm__card:hover:not(:disabled) {
  border-color: #45546a;
  background: rgba(255, 255, 255, 0.08);
}

.qm__card:disabled { opacity: 0.5; cursor: not-allowed; }

.qm__card--on {
  border-color: #6ea8fe;
  background: rgba(110, 168, 254, 0.14);
  box-shadow: var(--sh-ring-primary);
}

.qm__card-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  width: 100%;
}

.qm__label {
  font-size: var(--fs-sm);
  font-weight: 600;
  line-height: 1.3;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.qm__card--on .qm__label { color: #cfe0ff; }

.qm__check { flex: none; color: #6ea8fe; }

.qm__state {
  flex: none;
  font-size: var(--fs-xs);
  color: #9aa4b2;
}

.qm__tag {
  font-size: var(--fs-xs);
  line-height: 1.4;
  color: #8b95a5;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.qm__reason {
  font-size: var(--fs-xs);
  color: #d98282;
}

.qm__note {
  margin-top: 4px;
  padding: 8px 4px 2px;
  border-top: 1px solid #262e3b;
  font-size: var(--fs-xs);
  line-height: 1.5;
  color: #9aa4b2;
  white-space: normal;
}

@media (max-width: 720px) {
  .qm__grid { grid-template-columns: 1fr; }
}
</style>
