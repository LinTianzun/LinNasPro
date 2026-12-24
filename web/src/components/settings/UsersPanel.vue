<script setup lang="ts">
// 用户管理面板(admin):创建 / 改角色 / 停用启用 / 删除 / 重置密码。
import { onMounted, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnField from '@/components/ui/LnField.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnSelect from '@/components/ui/LnSelect.vue'
import {
  sessionsList,
  usersList,
  usersCreate,
  usersDelete,
  usersUpdate,
  type UserItem,
} from '@/api/modules/admin'
import { toast } from '@/stores/toast'
import { fmtTime } from '@/lib/format'
import { askConfirm } from '@/lib/confirm'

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

// 最近登录来自活跃会话(lastSeen);用户本身不存登录时间,这样不会多一次后端改动。
const lastSeen = ref<Record<string, number>>({})

async function load() {
  try {
    items.value = await usersList()
  } catch (e) {
    toast(e instanceof Error ? e.message : '读取用户失败', 'err')
  }
  try {
    const r = await sessionsList()
    const map: Record<string, number> = {}
    for (const it of r.sessions ?? []) {
      const prev = map[it.userId] ?? 0
      if (it.lastSeen > prev) map[it.userId] = it.lastSeen
    }
    lastSeen.value = map
  } catch {
    lastSeen.value = {}
  }
}

function lastSeenText(u: UserItem): string {
  const ts = lastSeen.value[u.id]
  return ts ? fmtTime(ts) : '—'
}

function initial(u: UserItem): string {
  return (u.username || '?').slice(0, 1).toUpperCase()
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
  if (!await askConfirm(`删除用户「${u.username}」?其会话将立即失效。`)) return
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

    <div class="up__table">
      <div class="up__thead">
        <span>用户</span>
        <span>角色</span>
        <span>最近登录</span>
        <span>状态</span>
        <span>操作</span>
      </div>
      <div v-for="u in items" :key="u.id" class="urow">
        <span class="urow__main">
          <img v-if="u.avatarUrl && u.avatarVersion" class="urow__av urow__av--img" :src="u.avatarUrl" alt="">
          <span v-else class="urow__av">{{ initial(u) }}</span>
          <span class="urow__who">
            <span class="urow__name">{{ u.displayName || u.username }}</span>
            <span class="urow__meta">@{{ u.username }} · 创建于 {{ fmtTime(u.createdAt) }}</span>
          </span>
        </span>
        <LnSelect class="up__role" :model-value="u.role" :options="roleOptions" :disabled="u.disabled" @change="setRole(u, String($event))" />
        <span class="urow__seen">{{ lastSeenText(u) }}</span>
        <span class="urow__state" :class="u.disabled ? 'urow__state--off' : 'urow__state--ok'">
          {{ u.disabled ? '已停用' : u.mustChangePassword ? '待改密' : '正常' }}
        </span>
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
.up__table { display: flex; flex-direction: column; }
.up__thead,
.urow {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 108px 132px 84px 214px;
  align-items: center;
  gap: var(--sp-3);
  padding: var(--sp-1) var(--sp-3);
}
.up__thead {
  min-height: var(--icon-hit-sm);
  font-size: var(--fs-xs);
  font-weight: 600;
  color: var(--l-text-dim);
  border-bottom: var(--stroke) solid var(--l-outline);
}
.urow {
  min-height: 54px;
  border-radius: var(--radius-md);
}
.urow:hover { background: var(--l-surface-high); }
.urow__main { display: flex; align-items: center; gap: var(--sp-3); min-width: 0; }
.urow__av--img { object-fit: cover; border: var(--stroke) solid var(--l-outline); }
.urow__av {
  width: 30px;
  height: 30px;
  flex: none;
  border-radius: 50%;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: var(--fs-sm);
  font-weight: 600;
  color: var(--l-primary);
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 14%, transparent);
}
.urow__who { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.urow__seen { font-size: var(--fs-sm); color: var(--l-text-dim); }
.urow__state {
  justify-self: start;
  font-size: var(--fs-xs);
  padding: 2px 10px;
  border-radius: var(--radius-pill);
  border: var(--stroke) solid transparent;
}
.urow__state--ok {
  color: var(--l-success);
  background: var(--l-success); /* fallback: color-mix 不支持时 */
  background: var(--l-success);  background: color-mix(in srgb, var(--l-success) 14%, transparent);
}
.urow__state--off {
  color: var(--l-danger);
  background: var(--l-danger); /* fallback: color-mix 不支持时 */
  background: var(--l-danger);  background: color-mix(in srgb, var(--l-danger) 12%, transparent);
}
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
  flex: none;
}
.up__ops { display: flex; gap: var(--sp-1); flex-wrap: wrap; }
.up__form { display: flex; flex-direction: column; gap: var(--sp-3); }
.up__select {
  width: 100%;
}
</style>
