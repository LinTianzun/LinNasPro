<script setup lang="ts">
// 重命名合集弹窗:从「我的合集」卡片 ⋯ 菜单直接改名,不必再绕进合集管理弹窗。
// 与合集管理弹窗里改名走同一个接口(collectionRename),保存后由父级刷新列表与详情。
import { computed, ref, watch } from 'vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnField from '@/components/ui/LnField.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import { toast } from '@/stores/toast'
import { collectionRename } from '@/api/modules/collection'

const props = defineProps<{ modelValue: boolean; collectionId: string; name: string }>()
const emit = defineEmits<{
  'update:modelValue': [v: boolean]
  saved: [c: { id: string; name: string }]
}>()

const open = computed({
  get: () => props.modelValue,
  set: (v: boolean) => emit('update:modelValue', v),
})
const value = ref('')
const busy = ref(false)

watch(
  () => props.modelValue,
  (v) => {
    if (v) {
      value.value = props.name
      busy.value = false
    }
  },
)

async function submit(): Promise<void> {
  const v = value.value.trim()
  if (!v || busy.value) return
  if (v === props.name.trim()) {
    open.value = false
    return
  }
  busy.value = true
  try {
    const c = await collectionRename(props.collectionId, v)
    toast(`已重命名为「${c.name || v}」`, 'ok')
    open.value = false
    emit('saved', { id: props.collectionId, name: c.name || v })
  } catch (e) {
    toast(e instanceof Error ? e.message : '重命名失败', 'err')
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <LnModal v-model="open" title="重命名合集" width="380px">
    <LnField label="合集名称">
      <LnInput v-model="value" data-testid="collection-rename-input" :maxlength="100" @keyup.enter="submit" />
    </LnField>
    <template #footer>
      <LnBtn variant="ghost" @click="open = false">取消</LnBtn>
      <LnBtn variant="primary" :disabled="!value.trim() || busy" data-testid="collection-rename-ok" @click="submit">
        {{ busy ? '保存中…' : '保存' }}
      </LnBtn>
    </template>
  </LnModal>
</template>