<script setup lang="ts">
// 弱网低流量建议条(task-6):
//   - 只在 quality.lowProfileSuggestion 存在(弱网、已加载、当前档不在低流量档位清单、有可用低档)时出现;
//   - 档位名(「XXX」)只渲染服务端下发的 label,缺省回退档位 id,前端不拼中文译名;
//   - 只做建议,本身绝不调用 setProfile;用户点「切换」时把目标档 id 交给播放器(@apply),
//     「忽略」只在本次挂载生命周期内隐藏,不写任何持久化。
import { computed, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import { useQualityStore } from '@/stores/quality'

const emit = defineEmits<{
  apply: [profileId: string]
  dismiss: []
}>()

const quality = useQualityStore()
/** 本次会话(组件存活期间)是否已被用户忽略。 */
const dismissed = ref(false)

const suggestion = computed(() => quality.lowProfileSuggestion)
const visible = computed(() => !dismissed.value && suggestion.value !== null)
/** 建议档位的展示名:服务端 label,缺省回退 id。 */
const suggestionLabel = computed(() => {
  const hit = suggestion.value
  return hit ? (hit.label ?? '').trim() || hit.id : ''
})

function onApply() {
  const hit = suggestion.value
  if (!hit) return
  emit('apply', hit.id)
}

function onDismiss() {
  dismissed.value = true
  emit('dismiss')
}
</script>

<template>
  <div v-if="visible && suggestion" class="nsb" role="status" data-testid="network-suggest">
    <span class="nsb__text">
      当前网络较弱，建议切换到「{{ suggestionLabel }}」以降低带宽占用
    </span>
    <span class="nsb__actions">
      <LnBtn
        variant="primary"
        size="sm"
        class="nsb__apply"
        data-testid="network-suggest-apply"
        @click="onApply"
      >
        切换
      </LnBtn>
      <LnBtn
        variant="ghost"
        size="sm"
        class="nsb__dismiss"
        data-testid="network-suggest-dismiss"
        @click="onDismiss"
      >
        忽略
      </LnBtn>
    </span>
  </div>
</template>

<style scoped>
.nsb {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: var(--sp-2);
  padding: 6px var(--sp-2);
  border: var(--stroke) solid rgba(110, 168, 254, 0.4);
  border-radius: var(--radius-sm);
  background: rgba(24, 33, 46, 0.92);
  color: #dbe4ef;
  font-size: var(--fs-sm);
  line-height: 1.5;
}

.nsb__text {
  flex: 1 1 auto;
  min-width: 0;
}

.nsb__actions {
  display: flex;
  align-items: center;
  gap: 4px;
  flex: none;
}

.nsb .nsb__apply.ln-btn,
.nsb .nsb__dismiss.ln-btn {
  min-height: var(--icon-hit-sm);
  padding: 0 var(--sp-2);
  font-size: var(--fs-xs);
}

.nsb .nsb__dismiss.ln-btn {
  color: #9aa4b2;
}

.nsb .nsb__apply.ln-btn:hover:not(:disabled),
.nsb .nsb__dismiss.ln-btn:hover:not(:disabled) {
  transform: none;
  box-shadow: none;
  filter: none;
}

.nsb .nsb__apply.ln-btn::after,
.nsb .nsb__dismiss.ln-btn::after {
  display: none;
}
</style>
