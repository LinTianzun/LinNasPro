<script setup lang="ts">
// 清晰度菜单(T04):列出服务端下发的可用档位,显示服务端 label / note;
// 档位叫什么、为什么不可用都只来自服务端——这里不硬编码任何档位译名,
// 服务端没给(列表未加载 / 加载失败 / 某档位缺文案)时回退档位 id 本身。
// 切档只 emit 新 src,由外层播放器替换 <video src> 并在 loadedmetadata 后 seek 回原位置。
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
      <span class="qm__title">清晰度 <i>·</i> <em>当前 {{ quality.currentLabel }}</em></span>
    </div>
    <div v-if="props.switching" class="qm__hint">正在切换清晰度…</div>
    <div v-else-if="quality.loading && !quality.loaded" class="qm__hint">正在读取可用档位…</div>
    <!-- 档位被管理员停用/删除时 store 会把 currentProfileId 归回 original,展示名仍取服务端 label -->
    <div v-else-if="quality.error && !quality.loaded" class="qm__hint">
      档位读取失败,当前按「{{ quality.currentLabel }}」播放
    </div>
    <div v-else class="qm__list" role="listbox" aria-label="清晰度档位">
      <button
        v-for="p in entries"
        :key="p.id"
        type="button"
        role="option"
        class="qm__row"
        :class="{
          'qm__row--on': p.id === activeClarityId,
          'qm__row--off': p.available === false,
        }"
        :aria-selected="p.id === activeClarityId"
        :aria-disabled="p.available === false || busy || props.switching"
        :disabled="p.available === false || busy || props.switching"
        :data-testid="`quality-option-${p.id}`"
        @click="pick(p)"
      >
        <span class="qm__badge">{{ labelText(p) }}</span>
        <span class="qm__body">
          <span class="qm__label">{{ labelText(p) }}</span>
          <span v-if="p.note" class="qm__tag">{{ p.note }}</span>
          <span v-if="p.available === false && p.reason" class="qm__reason">{{ p.reason }}</span>
        </span>
        <span class="qm__state-slot">
          <span v-if="busy && pendingId === p.id" class="qm__state">切换中…</span>
          <LnIcon v-else-if="p.id === activeClarityId" name="check" :size="16" class="qm__check" />
        </span>
      </button>
    </div>
    <div v-if="quality.currentNote" class="qm__note" data-testid="quality-note">{{ quality.currentNote }}</div>
    <div class="qm__foot">
      <LnIcon name="settings" :size="13" />
      <span>共 {{ entries.length }} 个清晰度档位</span>
    </div>
  </div>
</template>

<style scoped>
.qm {
  width: 100%;
  min-width: 280px;
  max-width: 100%;
  padding: 14px 12px 10px;
  background: var(--l-surface);
  color: var(--l-text);
}

.qm__head {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 0 4px 10px;
  border-bottom: var(--stroke) solid var(--l-outline);
}
.qm__title {
  font-size: var(--fs-sm);
  font-weight: var(--fw-semibold);
  color: var(--l-text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.qm__title i { font-style: normal; color: var(--l-text-dim); margin: 0 2px; }
.qm__title em { font-style: normal; font-weight: 400; color: var(--l-text-dim); }

.qm__hint {
  padding: 18px 6px 12px;
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
}

.qm__list {
  display: flex;
  flex-direction: column;
  gap: 4px;
  max-height: min(46dvh, 360px);
  overflow-y: auto;
  padding: 10px 0 6px;
  scrollbar-width: thin;
}

.qm__row {
  position: relative;
  display: flex;
  align-items: center;
  gap: 12px;
  width: 100%;
  min-width: 0;
  padding: 9px 10px;
  border-radius: var(--radius-md);
  border: var(--stroke) solid transparent;
  background: transparent;
  color: var(--l-text);
  text-align: left;
  cursor: pointer;
  transition: border-color var(--dur-fast) var(--ease), background var(--dur-fast) var(--ease);
}
.qm__row:hover:not(:disabled) { background: var(--l-surface-high); }
.qm__row:focus-visible { outline: 2px solid var(--l-primary); outline-offset: 1px; }
.qm__row:disabled { opacity: 0.45; cursor: not-allowed; }
.qm__row--on {
  border-color: var(--l-primary);
  background: var(--l-surface-high);
  background: var(--l-primary);
  background: color-mix(in srgb, var(--l-primary) 10%, var(--l-surface));
}

.qm__badge {
  flex: none;
  display: grid;
  place-items: center;
  width: 42px;
  height: 42px;
  padding: 2px;
  border-radius: var(--radius-sm);
  background: var(--l-surface-high);
  border: var(--stroke) solid var(--l-outline);
  color: var(--l-text-dim);
  font-size: var(--fs-caption);
  font-weight: var(--fw-semibold);
  line-height: 1.15;
  text-align: center;
  overflow: hidden;
  word-break: break-all;
}
.qm__row--on .qm__badge {
  border-color: var(--l-primary);
  color: var(--l-primary);
  background: var(--l-surface);
  background: var(--l-primary);
  background: color-mix(in srgb, var(--l-primary) 14%, var(--l-surface));
}

.qm__body {
  flex: 1 1 auto;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.qm__label {
  font-size: var(--fs-sm);
  font-weight: var(--fw-semibold);
  line-height: 1.35;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.qm__row--on .qm__label { color: var(--l-primary); }
.qm__tag {
  font-size: var(--fs-xs);
  line-height: 1.4;
  color: var(--l-text-dim);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.qm__reason { font-size: var(--fs-xs); color: var(--l-danger); }

.qm__state-slot {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: flex-end;
  min-width: 20px;
}
.qm__check { color: var(--l-primary); }
.qm__state { font-size: var(--fs-caption); color: var(--l-text-dim); }

.qm__note {
  margin-top: 2px;
  padding: 9px 4px 2px;
  border-top: var(--stroke) solid var(--l-outline);
  font-size: var(--fs-xs);
  line-height: 1.55;
  color: var(--l-text-dim);
  white-space: normal;
}

.qm__foot {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-top: 8px;
  padding: 10px 10px 2px;
  border-top: var(--stroke) solid var(--l-outline);
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
</style>