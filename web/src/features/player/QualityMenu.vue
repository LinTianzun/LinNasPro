<script setup lang="ts">
// 清晰度菜单(T04):列出服务端下发的可用档位,显示服务端 label / note;
// 档位叫什么、为什么不可用都只来自服务端——这里不硬编码任何档位译名,
// 服务端没给(列表未加载 / 加载失败 / 某档位缺文案)时回退档位 id 本身。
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

/** 服务端下发的档位原样列出(不再本地补一条兜底 original 文案)。 */
const entries = computed<PublicQualityProfile[]>(() => {
  return quality.profiles.slice()
})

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
    <div class="qm__head">清晰度</div>
    <div v-if="props.switching" class="qm__hint">正在切换清晰度…</div>
    <div v-else-if="quality.loading && !quality.loaded" class="qm__hint">正在读取可用档位…</div>
    <!-- 档位被管理员停用/删除时 store 会把 currentProfileId 归回 original,展示名仍取服务端 label -->
    <div v-else-if="quality.error && !quality.loaded" class="qm__hint">
      档位读取失败,当前按「{{ quality.currentLabel }}」播放
    </div>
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
        <span class="qm__label">{{ labelText(p) }}</span>
        <!-- 档位说明与不可用原因 ⇒ 服务端下发,前端只渲染 -->
        <span v-if="p.note" class="qm__tag">{{ p.note }}</span>
        <span v-if="p.available === false && p.reason" class="qm__reason">{{ p.reason }}</span>
      </span>
    </LnBtn>
    <div v-if="quality.currentNote" class="qm__note" data-testid="quality-note">{{ quality.currentNote }}</div>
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
