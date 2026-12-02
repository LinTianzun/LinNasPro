<script setup lang="ts">
// 分享链接管理:创建(可选密码/有效期/下载上限/单次)、复制链接、访问统计、单个与批量撤销。
import { computed, onMounted, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnChip from '@/components/ui/LnChip.vue'
import LnField from '@/components/ui/LnField.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnSelect from '@/components/ui/LnSelect.vue'
import LnPageHead from '@/components/ui/LnPageHead.vue'
import LibraryPickModal from '@/features/browse/LibraryPickModal.vue'
import { sharesList, sharesCreate, sharesDelete, sharesDeleteBatch, type ShareItem } from '@/api/modules/shares'
import { toast } from '@/stores/toast'
import { fmtTime } from '@/lib/format'

const items = ref<ShareItem[]>([])
const loading = ref(false)
const checked = ref(new Set<string>())

const createOpen = ref(false)
const targetVPath = ref('')
const pickOpen = ref(false)
const pw = ref('')
const expires = ref<number>(0) // 0 永久 / 24 / 168 / 720 小时
const allowDl = ref(true)
const maxDl = ref('0')
const oneTime = ref(false)
const busy = ref(false)
const createdUrl = ref('')

async function load() {
  loading.value = true
  try {
    items.value = await sharesList()
  } catch (e) {
    toast(e instanceof Error ? e.message : '读取分享列表失败', 'err')
  } finally {
    loading.value = false
  }
}
onMounted(() => void load())

function fullUrl(s: ShareItem): string {
  return `${location.origin}${s.url}`
}

async function copyUrl(s: ShareItem) {
  try {
    await navigator.clipboard.writeText(fullUrl(s))
    toast('链接已复制', 'ok')
  } catch {
    toast(`复制失败,请手动复制:${fullUrl(s)}`, 'err')
  }
}

function toggleCheck(id: string) {
  if (checked.value.has(id)) checked.value.delete(id)
  else checked.value.add(id)
}

async function revoke(s: ShareItem) {
  try {
    await sharesDelete(s.id)
    toast(`已撤销:${s.name}`, 'ok')
    checked.value.delete(s.id)
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '撤销失败', 'err')
  }
}

async function revokeChecked() {
  const ids = Array.from(checked.value)
  if (ids.length === 0) return
  try {
    await sharesDeleteBatch(ids)
    toast(`已撤销 ${ids.length} 个链接`, 'ok')
    checked.value.clear()
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '批量撤销失败', 'err')
  }
}

// ---------- 创建 ----------
function beginCreate() {
  targetVPath.value = ''
  createdUrl.value = ''
  pickOpen.value = true
}

async function onPicked(vpaths: string[]) {
  pickOpen.value = false
  targetVPath.value = vpaths[0] ?? ''
  if (targetVPath.value) createOpen.value = true
}

async function doCreate() {
  if (!targetVPath.value || busy.value) return
  busy.value = true
  try {
    const r = await sharesCreate({
      vpath: targetVPath.value,
      expiresHours: expires.value,
      password: pw.value,
      allowDownload: allowDl.value,
      maxDownloads: Number(maxDl.value) > 0 ? Number(maxDl.value) : 0,
      oneTime: oneTime.value,
    })
    createdUrl.value = `${location.origin}${r.url}`
    pw.value = ''
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '创建失败', 'err')
  } finally {
    busy.value = false
  }
}

async function copyCreated() {
  try {
    await navigator.clipboard.writeText(createdUrl.value)
    toast('链接已复制', 'ok')
  } catch {
    toast('复制失败,请手动选择复制', 'err')
  }
}

const EXPIRES = [
  { value: 0, label: '永久有效' },
  { value: 24, label: '24 小时' },
  { value: 168, label: '7 天' },
  { value: 720, label: '30 天' },
]

const expiredCount = computed(() => items.value.filter((s) => s.disabled || s.expired).length)
const statusOf = (s: ShareItem) => (s.disabled ? '已失效' : s.expired ? '已过期' : '有效')
</script>

<template>
  <div class="pg">
    <LnPageHead
      :crumb="[{ label: '内容', to: '/browse' }, { label: '分享链接' }]"
      title="分享链接"
      sub="把文件或文件夹生成带密码 / 有效期 / 次数限制的链接,局域网内任何人可用浏览器打开;撤销后链接立即失效"
    >
      <template #meta>
        <div class="shares__stat">
          <span>共 <b>{{ items.length }}</b> 个链接</span>
          <span v-if="expiredCount > 0" class="shares__statbad">已失效 {{ expiredCount }}</span>
        </div>
      </template>
      <template #actions>
        <LnBtn v-if="checked.size > 0" variant="danger" size="sm" icon="trash" @click="revokeChecked">
          撤销选中({{ checked.size }})
        </LnBtn>
        <LnBtn variant="primary" size="sm" icon="link" @click="beginCreate">新建分享</LnBtn>
      </template>
    </LnPageHead>

    <div class="pgcard">
    <div v-if="loading" class="pgcenter"><LnSpinner /></div>
    <LnEmptyState v-else-if="items.length === 0" icon="link" title="还没有分享链接" hint="把文件或文件夹生成带密码 / 有效期 / 次数限制的链接,局域网内任何人可通过浏览器打开" />

    <div v-else class="shares__list">
      <div v-for="s in items" :key="s.id" class="shrow" :class="{ 'shrow--dead': s.disabled || s.expired }">
        <button class="shrow__check" type="button" :title="checked.has(s.id) ? '取消勾选' : '勾选'" @click="toggleCheck(s.id)">
          <LnIcon :name="checked.has(s.id) ? 'check-square' : 'check-square'" :size="16" :class="checked.has(s.id) ? 'shrow__check-on' : 'shrow__check-off'" />
        </button>
        <span class="shrow__main">
          <span class="shrow__name" :title="s.vpath">{{ s.name }}</span>
          <span class="shrow__meta">
            <LnChip :active="!s.disabled && !s.expired">{{ statusOf(s) }}</LnChip>
            {{ s.hasPassword ? '🔒 ' : '' }}{{ s.allowDownload ? '可下载' : '仅预览' }}
            <template v-if="s.oneTime"> · 单次</template>
            <template v-else-if="s.maxDownloads > 0"> · 剩余 {{ Math.max(0, s.remaining) }}/{{ s.maxDownloads }}</template>
            <template v-if="s.expiresAt > 0"> · {{ fmtTime(s.expiresAt) }} 到期</template>
            <template v-else> · 永久</template>
          </span>
          <span class="shrow__stats">访问 {{ s.visits }} · 下载 {{ s.downloads }}<template v-if="s.lastVisitIp"> · 最近 {{ s.lastVisitIp }}</template></span>
        </span>
        <div class="shrow__ops">
          <LnBtn variant="tonal" size="sm" icon="copy" @click="copyUrl(s)">复制链接</LnBtn>
          <LnBtn v-if="!s.disabled" variant="danger" size="sm" icon="x" @click="revoke(s)">撤销</LnBtn>
        </div>
      </div>
    </div>
    </div>

    <!-- 选择要分享的文件/目录(支持单选文件) -->
    <LibraryPickModal
      :open="pickOpen"
      title="选择要分享的文件或文件夹"
      :multiple="false"
      confirm-text="下一步"
      @update:open="pickOpen = $event"
      @confirm="onPicked"
    />

    <!-- 创建参数 -->
    <LnModal v-model="createOpen" title="新建分享链接" width="440px">
      <p v-if="createdUrl" class="shares__created">
        已创建:<br>
        <code class="shares__url">{{ createdUrl }}</code>
      </p>
      <div v-else class="shares__form">
        <LnField label="目标(已选择)">
          <span class="shares__target">{{ targetVPath }}</span>
        </LnField>
        <LnField label="访问密码" hint="留空则任何人可直接打开">
          <LnInput v-model="pw" type="password" placeholder="可选" />
        </LnField>
        <LnField label="有效期">
          <LnSelect v-model="expires" class="shares__select" :options="EXPIRES" full />
        </LnField>
        <label class="shares__opt">
          <input v-model="allowDl" type="checkbox">
          允许下载(取消则只能在线预览)
        </label>
        <LnField label="下载次数上限" hint="0 = 不限;达到上限后链接自动失效">
          <LnInput v-model.number="maxDl" :placeholder="'0'" />
        </LnField>
        <label class="shares__opt">
          <input v-model="oneTime" type="checkbox">
          单次链接(下载 1 次即失效)
        </label>
      </div>
      <template #footer>
        <template v-if="createdUrl">
          <LnBtn variant="tonal" icon="copy" @click="copyCreated">复制</LnBtn>
          <LnBtn variant="primary" @click="createOpen = false">完成</LnBtn>
        </template>
        <template v-else>
          <LnBtn variant="ghost" @click="createOpen = false">取消</LnBtn>
          <LnBtn variant="primary" :loading="busy" :disabled="!targetVPath" @click="doCreate">创建</LnBtn>
        </template>
      </template>
    </LnModal>
  </div>
</template>

<style scoped>
.shares__stat { display: flex; align-items: center; gap: var(--sp-3); margin-top: 8px; font-size: var(--fs-caption); color: var(--l-text-dim); }
.shares__stat b { color: var(--l-text); font-size: var(--fs-sm); }
.shares__statbad { color: var(--l-danger); }

.shares__list { display: flex; flex-direction: column; gap: 2px; }
.shrow {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  padding: var(--sp-2) var(--sp-3);
  border-radius: var(--radius-md);
}
.shrow:hover { background: var(--l-surface-high); }
.shrow--dead { opacity: 0.6; }
.shrow__check { color: var(--l-text-dim); display: inline-flex; flex: none; }
.shrow__check-on { color: var(--l-primary); }
.shrow__check-off { opacity: 0.3; }
.shrow:hover .shrow__check-off { opacity: 0.8; }
.shrow__main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.shrow__name {
  font-size: var(--fs-md);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.shrow__meta {
  display: flex;
  align-items: center;
  gap: var(--sp-1);
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  flex-wrap: wrap;
}
.shrow__stats { font-size: var(--fs-xs); color: var(--l-text-dim); }
.shrow__ops { display: flex; gap: var(--sp-2); flex: none; flex-wrap: wrap; }

.shares__form { display: flex; flex-direction: column; gap: var(--sp-3); }
.shares__target { font-size: var(--fs-sm); color: var(--l-text); word-break: break-all; }
.shares__opt {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
}
.shares__created { font-size: var(--fs-sm); color: var(--l-text-dim); margin-bottom: var(--sp-2); }
.shares__url {
  display: block;
  margin-top: var(--sp-1);
  padding: var(--sp-2) var(--sp-3);
  background: var(--l-surface-high);
  border-radius: var(--radius-sm);
  font-size: var(--fs-sm);
  color: var(--l-primary);
  word-break: break-all;
  user-select: all;
}
</style>
