<script setup lang="ts">
// 用户管理面板(admin):创建 / 改角色 / 停用启用 / 删除 / 重置密码。
import { onMounted, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnField from '@/components/ui/LnField.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnSelect from '@/components/ui/LnSelect.vue'
import { usersList, usersCreate, usersDelete, usersUpdate, type UserItem } from '@/api/modules/admin'
import { toast } from '@/stores/toast'
import { fmtTime } from '@/lib/format'

const items = ref<UserItem[]>([])
const createOpen = ref(false)
const username = ref('')
const password = ref('')
const role = ref<'user' | 'admin' | 'viewer'>('user')
const busy = ref(false)
const resetTarget = ref<UserItem | null>(null)
const newPw = ref('')
const roleOptions = [
  { value: 'user', label: 'user' },
  { value: 'admin', label: 'admin' },
  { value: 'viewer', label: 'viewer' },
]
const createRoleOptions = [
  { value: 'user', label: 'user(读写文件)' },
  { value: 'admin', label: 'admin(全部权限)' },
  { value: 'viewer', label: 'viewer(只读)' },
]

async function load() {
  try {
    items.value = await usersList()
  } catch (e) {
    toast(e instanceof Error ? e.message : '读取用户失败', 'err')
  }
}
onMounted(() => void load())

async function doCreate() {
  if (!username.value.trim() || password.value.length < 4) {
    toast('用户名不能为空,密码至少 4 位', 'err')
    return
  }
  busy.value = true
  try {
    await usersCreate(username.value.trim(), password.value, role.value)
    toast('用户已创建', 'ok')
    createOpen.value = false
    username.value = ''
    password.value = ''
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '创建失败', 'err')
  } finally {
    busy.value = false
  }
}

async function setRole(u: UserItem, r: string) {
  try {
    await usersUpdate(u.id, { role: r })
    toast(`已将 ${u.username} 设为 ${r}`, 'ok')
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '修改失败', 'err')
  }
}

async function toggleDisabled(u: UserItem) {
  try {
    await usersUpdate(u.id, { disabled: !u.disabled })
    toast(u.disabled ? '已启用' : '已停用', 'ok')
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '操作失败', 'err')
  }
}

async function doDelete(u: UserItem) {
  if (!confirm(`删除用户「${u.username}」?其会话将立即失效。`)) return
  try {
    await usersDelete(u.id)
    toast('已删除', 'ok')
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '删除失败', 'err')
  }
}

function openReset(u: UserItem) {
  resetTarget.value = u
  newPw.value = ''
}

async function doReset() {
  if (!resetTarget.value || newPw.value.length < 4) {
    toast('新密码至少 4 位', 'err')
    return
  }
  try {
    await usersUpdate(resetTarget.value.id, { password: newPw.value })
    toast('密码已重置', 'ok')
    resetTarget.value = null
  } catch (e) {
    toast(e instanceof Error ? e.message : '重置失败', 'err')
  }
}
</script>

<template>
  <div class="up">
    <div class="up__head">
      <span class="up__dim">{{ items.length }} 个用户</span>
      <LnBtn variant="primary" size="sm" icon="plus" @click="createOpen = true">新建用户</LnBtn>
    </div>

    <div class="up__list">
      <div v-for="u in items" :key="u.id" class="urow">
        <span class="urow__main">
          <span class="urow__name">{{ u.username }}<span v-if="u.disabled" class="urow__badge">已停用</span></span>
          <span class="urow__meta">{{ u.role }} · 创建于 {{ fmtTime(u.createdAt) }}</span>
        </span>
        <LnSelect class="up__role" :model-value="u.role" :options="roleOptions" :disabled="u.disabled" @change="setRole(u, String($event))" />
        <div class="up__ops">
          <LnBtn variant="ghost" size="sm" icon="key" @click="openReset(u)">改密</LnBtn>
          <LnBtn variant="ghost" size="sm" @click="toggleDisabled(u)">{{ u.disabled ? '启用' : '停用' }}</LnBtn>
          <LnBtn variant="danger" size="sm" icon="trash" @click="doDelete(u)">删除</LnBtn>
        </div>
      </div>
    </div>

    <!-- 创建用户 -->
    <LnModal v-model="createOpen" title="新建用户" width="380px">
      <div class="up__form">
        <LnField label="用户名"><LnInput v-model="username" /></LnField>
        <LnField label="初始密码" hint="至少 4 位"><LnInput v-model="password" type="password" /></LnField>
        <LnField label="角色">
          <LnSelect v-model="role" class="up__select" :options="createRoleOptions" full />
        </LnField>
      </div>
      <template #footer>
        <LnBtn variant="ghost" @click="createOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :loading="busy" @click="doCreate">创建</LnBtn>
      </template>
    </LnModal>

    <!-- 重置密码 -->
    <LnModal :model-value="resetTarget !== null" title="重置密码" width="380px" @update:model-value="resetTarget = null">
      <p class="up__dim">为「{{ resetTarget?.username }}」设置新密码:</p>
      <LnField label="新密码"><LnInput v-model="newPw" type="password" placeholder="至少 4 位" @enter="doReset" /></LnField>
      <template #footer>
        <LnBtn variant="ghost" @click="resetTarget = null">取消</LnBtn>
        <LnBtn variant="primary" @click="doReset">确定</LnBtn>
      </template>
    </LnModal>
  </div>
</template>

<style scoped>
.up { display: flex; flex-direction: column; gap: var(--sp-3); }
.up__head { display: flex; align-items: center; justify-content: space-between; }
.up__dim { font-size: var(--fs-sm); color: var(--l-text-dim); }
.up__list { display: flex; flex-direction: column; gap: 2px; }
.urow {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  min-height: 50px;
  padding: var(--sp-1) var(--sp-3);
  border-radius: var(--radius-md);
}
.urow:hover { background: var(--l-surface-high); }
.urow__main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.urow__name { font-size: var(--fs-md); display: flex; align-items: center; gap: var(--sp-2); }
.urow__badge {
  font-size: var(--fs-xs);
  color: var(--l-danger);
  border: var(--stroke) solid var(--l-danger);
  border-radius: var(--radius-pill);
  padding: 0 8px;
}
.urow__meta { font-size: var(--fs-caption); color: var(--l-text-dim); }
.up__role {
  min-height: 32px;
  padding: 0 var(--sp-2);
  background: var(--l-surface-high);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  color: var(--l-text);
  font-size: var(--fs-sm);
  flex: none;
}
.up__ops { display: flex; gap: var(--sp-1); flex-wrap: wrap; }
.up__form { display: flex; flex-direction: column; gap: var(--sp-3); }
.up__select {
  width: 100%;
  min-height: 44px;
  padding: 0 var(--sp-3);
  background: var(--l-surface-high);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  color: var(--l-text);
}
</style>
