<script setup lang="ts">
// 合并记录 / 引用树查看器：双 Tab。数据由父级用 spaceTree 构建后传入。
import { ref, watch } from 'vue'
import LnModal from '@/components/ui/LnModal.vue'
import { fmtTime } from '@/lib/format'
import type { SpaceMessage } from '@/api/modules/space'
import type { TreeNode } from './spaceTree'
import { snippet } from './spaceTree'

const props = withDefaults(defineProps<{
  open: boolean
  title?: string
  sub?: string
  records?: SpaceMessage[]
  tree?: TreeNode[]
}>(), {
  title: '聊天记录',
  sub: '',
  records: () => [],
  tree: () => [],
})

const emit = defineEmits<{ 'update:open': [v: boolean] }>()
const tab = ref<'linear' | 'tree'>('linear')
watch(() => props.open, (v) => { if (v) tab.value = 'linear' })

function who(m: SpaceMessage): string {
  return m.deviceName || m.sender || '未知'
}
</script>

<template>
  <LnModal :model-value="open" :title="title" width="640px" @update:model-value="emit('update:open', $event)">
    <div class="viewer">
      <div class="viewer__tabs">
        <span role="button" tabindex="0" class="viewer__tab" :class="{ on: tab === 'linear' }" type="button" @click="tab = 'linear'">合并记录</span>
        <span role="button" tabindex="0" class="viewer__tab" :class="{ on: tab === 'tree' }" type="button" @click="tab = 'tree'">消息引用树</span>
        <span v-if="sub" class="viewer__sub">{{ sub }}</span>
      </div>

      <div v-if="tab === 'linear'" class="viewer__body">
        <div v-if="records.length === 0" class="viewer__empty">没有可展示的消息</div>
        <div v-for="m in records" :key="m.seq" class="viewer__card">
          <div class="viewer__meta"><b>{{ who(m) }}</b><span>{{ fmtTime(m.created) }}</span></div>
          <div class="viewer__text">{{ m.text || '[附件]' }}</div>
          <div v-if="m.replyText" class="viewer__quote">回复 {{ m.replySender || '消息' }}：{{ snippet(m.replyText, 40) }}</div>
        </div>
      </div>

      <div v-else class="viewer__body">
        <div v-if="tree.length === 0" class="viewer__empty">没有引用关系</div>
        <div v-else class="viewer__tree">
          <div v-for="n in tree" :key="n.seq" class="viewer__node" :class="{ 'viewer__node--root': n.depth === 0 }">
            <div class="viewer__box">
              <div class="viewer__meta"><b>{{ who(n.msg) }}</b><span>#{{ n.seq }}</span></div>
              <div class="viewer__text">{{ snippet(n.msg.text || '[附件]', 80) }}</div>
            </div>
            <div v-if="n.children.length" class="viewer__kids">
              <div v-for="c in n.children" :key="c.seq" class="viewer__node">
                <div class="viewer__box">
                  <div class="viewer__meta"><b>{{ who(c.msg) }}</b><span>#{{ c.seq }}</span></div>
                  <div class="viewer__text">{{ snippet(c.msg.text || '[附件]', 80) }}</div>
                </div>
                <div v-if="c.children.length" class="viewer__kids">
                  <div v-for="g in c.children" :key="g.seq" class="viewer__node">
                    <div class="viewer__box">
                      <div class="viewer__meta"><b>{{ who(g.msg) }}</b><span>#{{ g.seq }}</span></div>
                      <div class="viewer__text">{{ snippet(g.msg.text || '[附件]', 80) }}</div>
                    </div>
                  </div>
                </div>
              </div>
            </div>
          </div>
        </div>
      </div>
    </div>
  </LnModal>
</template>

<style scoped>
.viewer { display: flex; flex-direction: column; gap: 12px; }
.viewer__tabs { display: flex; align-items: center; gap: 4px; background: var(--l-surface-high); padding: 3px; border-radius: var(--radius-md); }
.viewer__tab { border: none; background: transparent; color: var(--l-text-dim); font-size: var(--fs-xs); padding: 6px 12px; border-radius: var(--radius-sm); cursor: pointer; }
.viewer__tab.on { background: var(--l-surface); color: var(--l-primary); }
.viewer__sub { margin-left: auto; font-size: var(--fs-caption); color: var(--l-text-dim); }
.viewer__body { display: flex; flex-direction: column; gap: 10px; max-height: 56vh; overflow-y: auto; padding-right: 4px; }
.viewer__empty { font-size: var(--fs-caption); color: var(--l-text-dim); padding: 16px 0; text-align: center; }
.viewer__card { background: var(--l-surface-high); border: 1px solid var(--l-outline); border-radius: var(--radius-md); padding: 10px 12px; }
.viewer__meta { display: flex; justify-content: space-between; font-size: var(--fs-caption); color: var(--l-text-dim); margin-bottom: 5px; }
.viewer__meta b { color: var(--l-primary); font-size: var(--fs-xs); }
.viewer__text { font-size: var(--fs-sm); color: var(--l-text); line-height: 1.55; white-space: pre-wrap; word-break: break-word; }
.viewer__quote { margin-top: 6px; font-size: var(--fs-caption); color: var(--l-text-dim); background: var(--l-surface); border-left: 3px solid var(--l-primary); padding: 4px 8px; border-radius: var(--radius-xs); }
.viewer__tree { display: flex; flex-direction: column; gap: 10px; }
.viewer__node { position: relative; padding-left: 18px; border-left: 2px solid var(--l-outline); margin-left: 8px; }
.viewer__node--root { margin-left: 0; border-left-color: transparent; padding-left: 0; }
.viewer__box { background: var(--l-surface-high); border: 1px solid var(--l-outline); border-radius: var(--radius-md); padding: 10px 12px; }
.viewer__kids { display: flex; flex-direction: column; gap: 8px; margin-top: 8px; }
</style>
