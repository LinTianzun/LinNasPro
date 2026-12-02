<script setup lang="ts">
// 「我的收藏」页:按账号保存的文件 / 文件夹快捷入口。
// 语义与「我的文件」一致:单击=选中看详情、双击=打开(文件夹进浏览页,文件进预览/下载)。
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import LnCard from '@/components/ui/LnCard.vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import { favoritesList, favoritesRemove, splitVPath, type FavoriteItem } from '@/api/modules/favorites'
import { fmtTime, fileKind, fileIcon } from '@/lib/format'
import { toast } from '@/stores/toast'

const router = useRouter()
const items = ref<FavoriteItem[]>([])
const loading = ref(true)
const sel = ref<string>('')

async function load() {
  loading.value = true
  try {
    items.value = await favoritesList()
  } catch (e) {
    toast(e instanceof Error ? e.message : '读取收藏失败', 'err')
  } finally {
    loading.value = false
  }
}

function open(it: FavoriteItem) {
  const { lib, path } = splitVPath(it.vpath)
  router.push({ path: '/browse', query: { lib, path } })
}

async function unstar(it: FavoriteItem) {
  try {
    items.value = await favoritesRemove(it.vpath)
    if (sel.value === it.vpath) sel.value = ''
    toast('已取消收藏', 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '取消收藏失败', 'err')
  }
}

onMounted(load)
</script>

<template>
  <div class="fav">
    <div class="fav__head">
      <div>
        <h1 class="fav__title">我的收藏</h1>
        <p class="fav__sub">按账号保存,换设备登录同样可见;文件变动后会提示失效。</p>
      </div>
      <LnBtn variant="ghost" :disabled="loading" @click="load">
        <LnIcon name="refresh" :size="16" /> 刷新
      </LnBtn>
    </div>

    <LnCard>
      <div v-if="loading" class="fav__hint">正在读取…</div>
      <LnEmptyState v-else-if="!items.length" icon="star" title="还没有收藏" hint="在「我的文件」里点条目右侧的 ☆ 即可加入收藏。" />
      <ul v-else class="fav__list">
        <li
          v-for="it in items"
          :key="it.vpath"
          class="fav__row"
          :class="{ 'fav__row--cur': sel === it.vpath }"
          @click="sel = it.vpath"
          @dblclick="open(it)"
        >
          <span class="fav__ic"><LnIcon :name="fileIcon(it.name, it.isDir)" :size="17" /></span>
          <span class="fav__main">
            <span class="fav__nm">{{ it.name }}</span>
            <span class="fav__meta">{{ it.isDir ? '文件夹' : fileKind(it.name) }} · {{ fmtTime(it.addedAt) }} 收藏</span>
          </span>
          <span class="fav__path">{{ it.vpath }}</span>
          <span class="fav__ops" @click.stop>
            <LnBtn variant="ghost" size="sm" @click="open(it)">打开</LnBtn>
            <LnBtn variant="ghost" size="sm" @click="unstar(it)">取消收藏</LnBtn>
          </span>
        </li>
      </ul>
    </LnCard>
  </div>
</template>

<style scoped>
.fav { display: flex; flex-direction: column; gap: var(--sp-4); }
.fav__head { display: flex; align-items: flex-start; justify-content: space-between; gap: var(--sp-3); }
.fav__title { margin: 0; font-size: var(--fs-xl); font-weight: 650; }
.fav__sub { margin: 4px 0 0; color: var(--l-text-dim); font-size: var(--fs-caption); }
.fav__hint { padding: var(--sp-5); color: var(--l-text-dim); text-align: center; }
.fav__list { list-style: none; margin: 0; padding: 0; }
.fav__row {
  display: flex; align-items: center; gap: var(--sp-3);
  padding: 9px var(--sp-3); border-radius: var(--radius-sm); cursor: default;
}
.fav__row:hover { background: var(--l-surface-high); }
.fav__row--cur { background: rgb(40 91 200 / 0.08); background: color-mix(in srgb, var(--l-primary) 8%, transparent); }
.fav__ic {
  width: 34px; height: 34px; flex: none; display: flex; align-items: center; justify-content: center;
  border-radius: var(--radius-sm); background: var(--l-surface-high); color: var(--l-text-dim);
}
.fav__main { display: flex; flex-direction: column; min-width: 0; flex: 1; }
.fav__nm { font-size: var(--fs-sm); font-weight: 550; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.fav__meta { color: var(--l-text-dim); font-size: var(--fs-xs); }
.fav__path {
  max-width: 34%; color: var(--l-text-dim); font-size: var(--fs-xs);
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
}
.fav__ops { display: flex; gap: 4px; flex: none; }
</style>
