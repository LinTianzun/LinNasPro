<script setup lang="ts">
// 对话空间：单条消息行（新设计稿视觉）。
// 纯展示组件：所有动作交给父级回调，内部只负责渲染与悬浮条显隐。
import { computed } from 'vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import type { SpaceAttachment, SpaceMessage } from '@/api/modules/space'
import { fmtSize, fmtTime, fileIcon } from '@/lib/format'
import { isAudioAttachment, isImageAttachment, isVideoAttachment } from '@/lib/space'
import { attachmentUrl } from './spaceModel'
import { thumbUrlOf } from './spaceFiles'
import { richTextParts } from './spaceLocalState'
import { QUICK_EMOJIS } from './useSpaceReactions'
import type { ReactionEntry } from './spaceMessageTypes'

const props = withDefaults(defineProps<{
  msg: SpaceMessage
  mine: boolean
  who: string
  /** 发送者账号头像(来自账号资料);为空时回落到按发送平台渲染的图标。 */
  senderAvatar?: string
  flash?: boolean
  selected?: boolean
  selectMode?: boolean
  starred?: boolean
  pinned?: boolean
  reactions?: ReactionEntry[]
  threadCount?: number
  quoteDeletedIds?: number[]
  copyImageSupported?: boolean
  thumbFailed?: Record<string, boolean>
  searchHit?: boolean
  /** 搜索关键词,用于正文/引用片段内的关键词高亮。 */
  searchQuery?: string
  /** 正文里 @了我 / @所有人：显示提及通知语义。 */
  mentionedMe?: boolean
  /** 生命周期状态:已落盘 / 已同步设备（发送中由输入区显示,失败由独立重试条目显示）。 */
  deliveryStatus?: 'saved' | 'synced' | ''
  /** 已从落盘列表移除的附件 id,不再出现在消息卡片中。 */
  hiddenIds?: Set<string>
}>(), {
  flash: false,
  selected: false,
  selectMode: false,
  starred: false,
  pinned: false,
  reactions: () => [],
  threadCount: 0,
  quoteDeletedIds: () => [],
  copyImageSupported: false,
  thumbFailed: () => ({}),
  searchHit: false,
  searchQuery: '',
  mentionedMe: false,
  deliveryStatus: '',
  hiddenIds: () => new Set<string>(),
  senderAvatar: '',
})

const emit = defineEmits<{
  check: []
  react: [emoji: string]
  copy: []
  reply: []
  star: []
  pin: []
  multi: []
  del: []
  recall: []
  quoteJump: []
  thread: []
  image: [att: SpaceAttachment]
  copyImage: [att: SpaceAttachment]
  save: [att: SpaceAttachment]
  thumbError: [id: string]
  openLink: [url: string]
  removeFile: [att: SpaceAttachment]
}>()

const bubbleText = computed(() => props.msg.text || '')
const showQuote = computed(() => !!(props.msg.replyTo || props.msg.replyText))
const quoteDeleted = computed(() => !!props.msg.replyTo && props.quoteDeletedIds.includes(props.msg.replyTo))

/** 从正文里识别 http(s) 链接，渲染成 link-card（设计稿形态）。 */
const linkUrl = computed(() => {
  const m = bubbleText.value.match(/https?:\/\/[^\s<>"']+/)
  return m ? m[0] : ''
})
const linkDomain = computed(() => {
  if (!linkUrl.value) return ''
  try {
    return new URL(linkUrl.value).hostname + new URL(linkUrl.value).pathname.slice(0, 24)
  } catch {
    return linkUrl.value.slice(0, 40)
  }
})
const textWithoutLink = computed(() => (linkUrl.value ? bubbleText.value.replace(linkUrl.value, '').trim() : bubbleText.value))
/** @提及 + 搜索命中的正文切片。 */
const textParts = computed(() => richTextParts(textWithoutLink.value, props.searchQuery))
const quoteParts = computed(() => richTextParts(props.msg.replyText || '', props.searchQuery))
/** 已从落盘列表移除的附件不再渲染（记录按会话持久化，可撤销）。 */
const visibleAtts = computed(() => (props.msg.attachments ?? []).filter((a) => !props.hiddenIds.has(a.id)))

function deviceKind(): 'android' | 'ios' | 'pc' | '' {
  const p = (props.msg.platform || '').toLowerCase()
  if (p.includes('android')) return 'android'
  if (p.includes('ios') || p.includes('iphone') || p.includes('ipad')) return 'ios'
  if (p.includes('web') || p.includes('pc') || p.includes('desktop') || p.includes('windows')) return 'pc'
  const n = (props.msg.deviceName || '').toLowerCase()
  if (n.includes('android') || n.includes('真我') || n.includes('手机')) return 'android'
  if (n.includes('iphone') || n.includes('ipad') || n.includes('ios')) return 'ios'
  if (n.includes('chrome') || n.includes('web') || n.includes('pc')) return 'pc'
  return ''
}
/** 头像/平台图标按消息实际发送平台显示:同一账号从手机发显示手机,从电脑发显示电脑。 */
const deviceIsMobile = computed(() => {
  const k = deviceKind()
  return k === 'android' || k === 'ios'
})
</script>

<template>
  <article
    class="mrow"
    :class="{
      'mrow--mine': mine,
      'mrow--other': !mine,
      'mrow--flash': flash,
      'mrow--select': selectMode,
      'mrow--selected': selectMode && selected,
      'mrow--hit': searchHit,
    }"
  >
    <div class="mrow__check" role="button" tabindex="0" title="选择" @click.stop="emit('check')" @keydown.enter.stop.prevent="emit('check')">
      <LnIcon name="check" :size="13" />
    </div>

    <div class="mrow__avatar" :title="`${who} · ${msg.deviceName || '设备'}`">
      <img v-if="senderAvatar" class="mrow__avatar-img" :src="senderAvatar" :alt="who" loading="lazy" decoding="async" />
      <LnIcon v-else :name="deviceIsMobile ? 'smartphone' : 'monitor'" :size="15" />
    </div>

    <div class="mrow__body">
      <div class="mrow__hover">
        <div class="mrow__react-group">
          <span role="button" tabindex="0" v-for="e in QUICK_EMOJIS" :key="e" class="mrow__emoji" type="button" :title="`回应 ${e}`" @click.stop="emit('react', e)">{{ e }}</span>
        </div>
        <span role="button" tabindex="0" class="mrow__act" type="button" title="复制" @click.stop="emit('copy')"><LnIcon name="copy" :size="14" />复制</span>
        <span role="button" tabindex="0" class="mrow__act" type="button" title="回复" @click.stop="emit('reply')"><LnIcon name="chat" :size="14" />回复</span>
        <span role="button" tabindex="0" class="mrow__act" :class="{ on: starred }" type="button" :title="starred ? '取消收藏' : '收藏'" @click.stop="emit('star')">
          <LnIcon name="star" :size="14" />{{ starred ? '已收藏' : '收藏' }}
        </span>
        <span role="button" tabindex="0" class="mrow__act" :class="{ on: pinned }" type="button" :title="pinned ? '取消置顶' : '置顶'" @click.stop="emit('pin')">
          <LnIcon name="pin" :size="14" />{{ pinned ? '取消置顶' : '置顶' }}
        </span>
        <span role="button" tabindex="0" class="mrow__act" type="button" title="多选" @click.stop="emit('multi')"><LnIcon name="square" :size="14" />多选</span>
        <span v-if="mine && !msg.recalled" role="button" tabindex="0" class="mrow__act" type="button" title="撤回" @click.stop="emit('recall')"><LnIcon name="rotate" :size="14" />撤回</span>
        <span role="button" tabindex="0" class="mrow__act danger" type="button" title="删除" @click.stop="emit('del')"><LnIcon name="trash" :size="14" />删除</span>
      </div>

      <div class="mrow__bubble">
        <span role="button" tabindex="0" v-if="showQuote" class="mrow__quote" :class="{ 'mrow__quote--deleted': quoteDeleted }" type="button" @click.stop="emit('quoteJump')">
          <span class="mrow__quote-author">{{ quoteDeleted ? '原消息已删除' : `回复 ${msg.replySender || '消息'}` }}</span>
          <span class="mrow__quote-text">
            <template v-if="quoteDeleted">引用内容不可用</template>
            <template v-else-if="quoteParts.length">
              <template v-for="(p, i) in quoteParts" :key="i"><mark v-if="p.hit" class="hit">{{ p.text }}</mark><span v-else-if="p.mention" class="mrow__mention">{{ p.text }}</span><template v-else>{{ p.text }}</template></template>
            </template>
            <template v-else>引用消息</template>
          </span>
        </span>

        <p v-if="textParts.length" class="mrow__text">
          <template v-for="(p, i) in textParts" :key="i"><mark v-if="p.hit" class="hit">{{ p.text }}</mark><span v-else-if="p.mention" class="mrow__mention">{{ p.text }}</span><template v-else>{{ p.text }}</template></template>
        </p>

        <div v-if="linkUrl" class="mrow__link" role="link" tabindex="0" @click.stop="emit('openLink', linkUrl)" @keydown.enter.stop.prevent="emit('openLink', linkUrl)">
          <span class="mrow__link-ic"><LnIcon name="link" :size="16" /></span>
          <span class="mrow__link-body">
            <span class="mrow__link-title">{{ linkDomain }}</span>
            <span class="mrow__link-domain">{{ linkDomain }}</span>
          </span>
          <LnIcon name="link" :size="12" />
        </div>

        <div v-if="visibleAtts.length" class="mrow__atts">
          <template v-for="a in visibleAtts" :key="a.id">
            <span role="button" tabindex="0" v-if="isImageAttachment(a)" class="mrow__img" type="button" :title="a.name" @click.stop="emit('image', a)">
              <span class="mrow__img-tag">{{ (a.mime || 'image').split('/').pop()?.toUpperCase() }} · {{ fmtSize(a.size) }}</span>
              <img decoding="async" :src="attachmentUrl(a)" :alt="a.name" loading="lazy" />
              <span role="button" tabindex="0" class="mrow__img-del" title="从落盘列表删除" @click.stop="emit('removeFile', a)" @keydown.enter.stop.prevent="emit('removeFile', a)">
                <LnIcon name="x" :size="12" />
              </span>
            </span>
            <div v-else-if="isAudioAttachment(a)" class="mrow__media" :title="a.name">
              <audio controls preload="metadata" :src="attachmentUrl(a)" />
            </div>
            <div v-else-if="isVideoAttachment(a)" class="mrow__media" :title="a.name">
              <video controls playsinline preload="metadata" :src="attachmentUrl(a)" :poster="thumbUrlOf(a)" />
            </div>
            <div v-else class="mrow__file">
              <img v-if="!thumbFailed[a.id]" class="mrow__file-thumb" decoding="async" :src="thumbUrlOf(a)" :alt="a.name" loading="lazy" @error="emit('thumbError', a.id)" />
              <LnIcon v-else :name="fileIcon(a.name, false)" :size="22" />
              <span class="mrow__file-meta">
                <span class="mrow__file-name" :title="a.name">{{ a.name }}</span>
                <span class="mrow__file-size">{{ fmtSize(a.size) }}</span>
              </span>
            </div>
            <div class="mrow__file-acts">
              <a class="mrow__file-act" :href="attachmentUrl(a, true)" :download="a.name" title="下载" @click.stop><LnIcon name="download" :size="15" /></a>
              <span role="button" tabindex="0" v-if="isImageAttachment(a)" class="mrow__file-act" type="button" :title="copyImageSupported ? '复制图片' : '复制图片链接'" @click.stop="emit('copyImage', a)">
                <LnIcon name="copy" :size="15" />
              </span>
              <span role="button" tabindex="0" v-if="!selectMode" class="mrow__file-act mrow__file-save" type="button" title="保存到存储库" @click.stop="emit('save', a)">
                <LnIcon name="folder-plus" :size="15" />
              </span>
            </div>
          </template>
        </div>
      </div>

      <div v-if="reactions.length" class="mrow__reactions">
        <span role="button" tabindex="0"
          v-for="r in reactions"
          :key="r.emoji"
          class="mrow__pill"
          :class="{ mine: r.mine }"
          type="button"
          @click.stop="emit('react', r.emoji)"
        >{{ r.emoji }} <span>{{ r.count }}</span></span>
      </div>

      <div class="mrow__meta">
        <span>{{ who }}</span>
        <span v-if="deviceKind()" class="mrow__device" :class="`mrow__device--${deviceKind() === 'pc' ? 'pc' : 'android'}`">
          <LnIcon :name="deviceIsMobile ? 'smartphone' : 'monitor'" :size="11" />
          {{ msg.deviceName || (deviceIsMobile ? 'Android' : 'PC') }}
        </span>
        <span v-if="mentionedMe" class="mrow__mention-me">提及了我</span>
        <span>{{ fmtTime(msg.created) }}</span>
        <span v-if="deliveryStatus" class="mrow__delivery" :class="{ synced: deliveryStatus === 'synced' }">
          <LnIcon :name="deliveryStatus === 'synced' ? 'check' : 'drive'" :size="10" />
          {{ deliveryStatus === 'synced' ? '已同步设备' : '已落盘' }}
        </span>
        <span v-else-if="msg.attachments?.length" class="mrow__saved"><LnIcon name="check" :size="10" /> 已落盘</span>
        <span v-if="msg.starred" class="mrow__starred"><LnIcon name="star" :size="10" /> 已收藏</span>
        <span role="button" tabindex="0" v-if="threadCount > 0" class="mrow__thread" type="button" :title="`查看 ${threadCount} 条引用`" @click.stop="emit('thread')">
          <LnIcon name="chat" :size="11" /> {{ threadCount }}
        </span>
      </div>
    </div>
  </article>
</template>

<style scoped>
.mrow { position: relative; display: flex; align-items: flex-start; gap: 10px; max-width: 78%; align-self: flex-start; padding: 2px 0; }
.mrow--mine { align-self: flex-end; flex-direction: row-reverse; }
.mrow:hover { z-index: 25; }
/* 多选态:把勾选框收进消息行内部(通过 padding 让位),不再用负偏移挂在列表 padding 外侧被裁切。 */
.mrow--select { padding-left: 34px; }
.mrow--mine.mrow--select { padding-left: 0; padding-right: 34px; }
.mrow__check { position: absolute; top: 8px; left: 0; width: 22px; height: 22px; border-radius: 50%; border: 2px solid var(--l-outline); background: var(--l-surface); display: flex; align-items: center; justify-content: center; color: transparent; cursor: pointer; opacity: 0; pointer-events: none; transition: all 0.15s; z-index: 6; }
.mrow--mine .mrow__check { left: auto; right: 0; }
.mrow--select .mrow__check { opacity: 1; pointer-events: auto; }
.mrow:hover .mrow__check { border-color: var(--l-primary); }
.mrow--selected .mrow__check { background: var(--l-primary); border-color: var(--l-primary); color: var(--l-on-primary); }
.mrow__avatar { width: 34px; height: 34px; border-radius: var(--radius-pill); display: flex; align-items: center; justify-content: center; flex: none; margin-top: 2px; border: 1px solid var(--l-outline); background: var(--l-surface-high); color: var(--l-primary); overflow: hidden; }
.mrow__avatar-img { width: 100%; height: 100%; object-fit: cover; border-radius: inherit; }
.mrow--mine .mrow__avatar { background: var(--l-primary); color: var(--l-on-primary); border-color: transparent; }
.mrow__body { display: flex; flex-direction: column; align-items: flex-start; min-width: 0; position: relative; }
.mrow--mine .mrow__body { align-items: flex-end; }
.mrow__hover { position: absolute; bottom: calc(100% + 4px); left: 0; display: flex; align-items: center; gap: 2px; background: var(--l-surface-high); border: 1px solid var(--l-outline); border-radius: var(--radius-md); padding: 2px 5px; box-shadow: var(--sh-ink-2); opacity: 0; pointer-events: none; transform: translateY(6px); transition: opacity 0.16s ease, transform 0.16s ease; z-index: 35; white-space: nowrap; }
.mrow__hover::after { content: ''; position: absolute; left: 0; right: 0; top: 100%; height: 14px; background: transparent; }
.mrow--mine .mrow__hover { left: auto; right: 0; }
.mrow:hover .mrow__hover, .mrow__hover:hover { opacity: 1; pointer-events: auto; transform: translateY(0); }
.mrow__react-group { display: flex; align-items: center; gap: 1px; padding-right: 5px; margin-right: 3px; border-right: 1px solid var(--l-outline); }
.mrow__emoji { border: none; background: transparent; font-size: var(--fs-md); cursor: pointer; padding: 3px 4px; border-radius: var(--radius-sm); line-height: 1; }
.mrow__emoji:hover { background: var(--l-surface); }
.mrow__act { border: none; background: transparent; color: var(--l-text-dim); font-size: var(--fs-xs); cursor: pointer; padding: 4px 7px; border-radius: var(--radius-sm); display: flex; align-items: center; gap: 4px; white-space: nowrap; }
.mrow__act:hover { background: var(--l-surface); color: var(--l-primary); }
.mrow__act.on { color: var(--l-amber); }
.mrow__act.danger:hover { color: var(--l-danger); }
.mrow__bubble { padding: 10px 14px; border-radius: var(--radius-lg); font-size: var(--fs-sm); line-height: 1.55; word-break: break-word; transition: 0.15s; border: 1px solid var(--l-outline); background: var(--l-surface); color: var(--l-text); border-top-left-radius: var(--radius-xs); }
.mrow--mine .mrow__bubble { background: var(--l-primary); color: var(--l-on-primary); border-color: transparent; border-top-left-radius: var(--radius-lg); border-top-right-radius: var(--radius-xs); }
.mrow--flash .mrow__bubble { box-shadow: var(--sh-ring-primary); }
.mrow--hit .mrow__bubble { box-shadow: var(--sh-ring-amber); }
.mrow--selected .mrow__bubble { box-shadow: var(--sh-ring-primary-strong); }
.mrow__quote { display: flex; flex-direction: column; gap: 2px; width: 100%; padding: 6px 9px; border-radius: var(--radius-sm); margin-bottom: 6px; font-size: var(--fs-xs); cursor: pointer; text-align: left; border: none; border-left: 3px solid var(--l-primary); background: var(--l-surface-high); color: var(--l-text-dim); }
.mrow--mine .mrow__quote { background: var(--l-surface); border-left-color: var(--l-on-primary); color: var(--l-on-primary); }
.mrow__quote-author { font-weight: 500; }
.mrow__quote-text { display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; opacity: 0.9; }
.mrow__quote--deleted .mrow__quote-text { font-style: italic; }
.mrow__text { white-space: pre-wrap; }
.mrow__link { display: flex; align-items: center; gap: 10px; background: var(--l-surface-high); border: 1px solid var(--l-outline); border-left: 3px solid var(--l-primary); border-radius: var(--radius-md); padding: 10px 12px; margin-top: 8px; max-width: 360px; cursor: pointer; }
.mrow--mine .mrow__link { background: var(--l-surface); border-left-color: var(--l-on-primary); }
.mrow__link-ic { width: 36px; height: 36px; border-radius: var(--radius-sm); background: var(--l-surface); color: var(--l-primary); display: flex; align-items: center; justify-content: center; flex: none; }
.mrow__link-body { flex: 1; min-width: 0; display: flex; flex-direction: column; }
.mrow__link-title { font-size: var(--fs-sm); font-weight: 500; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.mrow__link-domain { font-size: var(--fs-caption); color: var(--l-text-dim); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.mrow__atts { display: flex; flex-direction: column; gap: 6px; }
.mrow__img { position: relative; display: block; border: 1px solid var(--l-outline); border-radius: var(--radius-md); overflow: hidden; padding: 0; background: var(--l-surface-high); cursor: pointer; max-width: 240px; }
.mrow__img img { display: block; max-width: 240px; max-height: 240px; object-fit: cover; }
.mrow__img-tag { position: absolute; top: 5px; left: 5px; z-index: 2; font-size: var(--fs-caption); background: var(--l-surface); color: var(--l-text); border: 1px solid var(--l-outline); border-radius: var(--radius-xs); padding: 1px 5px; }
.mrow__media { max-width: 260px; }
.mrow__media audio, .mrow__media video { width: 100%; max-width: 260px; }
.mrow__file { display: flex; align-items: center; gap: 8px; padding: 8px 10px; border-radius: var(--radius-md); border: 1px solid var(--l-outline); background: var(--l-surface-high); max-width: 280px; }
.mrow__file-thumb { width: 34px; height: 34px; border-radius: var(--radius-sm); object-fit: cover; }
.mrow__file-meta { min-width: 0; display: flex; flex-direction: column; }
.mrow__file-name { font-size: var(--fs-xs); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.mrow__file-size { font-size: var(--fs-caption); color: var(--l-text-dim); }
.mrow__file-acts { display: flex; gap: 4px; }
.mrow__file-act { border: none; background: transparent; color: var(--l-text-dim); padding: 4px; border-radius: var(--radius-sm); cursor: pointer; display: inline-flex; align-items: center; }
.mrow__file-act:hover { background: var(--l-surface); color: var(--l-primary); }
.mrow__file-save:hover { color: var(--l-success); }
.mrow__reactions { display: flex; gap: 5px; margin-top: 6px; flex-wrap: wrap; }
.mrow__pill { display: inline-flex; align-items: center; gap: 4px; background: var(--l-surface); border: 1px solid var(--l-outline); padding: 2px 8px; border-radius: var(--radius-pill); font-size: var(--fs-caption); cursor: pointer; }
.mrow__pill:hover, .mrow__pill.mine { border-color: var(--l-primary); color: var(--l-primary); }
.mrow__meta { font-size: var(--fs-caption); color: var(--l-text-dim); margin-top: 5px; padding: 0 2px; display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.mrow--mine .mrow__meta { justify-content: flex-end; }
.mrow__device { display: inline-flex; align-items: center; gap: 3px; padding: 1px 6px; border-radius: var(--radius-xs); border: 1px solid var(--l-outline); }
.mrow__device--android { color: var(--l-success); }
.mrow__device--pc { color: var(--l-primary); }
.mrow__thread { border: 1px solid var(--l-outline); background: var(--l-surface); color: var(--l-primary); border-radius: var(--radius-pill); padding: 1px 6px; font-size: var(--fs-caption); cursor: pointer; display: inline-flex; align-items: center; gap: 3px; }
.mrow__saved { display: inline-flex; align-items: center; gap: 2px; color: var(--l-success); }
.mrow__mention-me { display: inline-flex; align-items: center; padding: 0 5px; border: var(--stroke) solid var(--l-primary); border-radius: var(--radius-xs); background: var(--l-surface-high); color: var(--l-primary); font-weight: 600; }
.mrow__starred { display: inline-flex; align-items: center; gap: 2px; color: var(--l-amber); }
.mrow__delivery { display: inline-flex; align-items: center; gap: 2px; color: var(--l-text-dim); }
.mrow__delivery.synced { color: var(--l-success); }
.mrow__mention { color: var(--l-primary); font-weight: 600; }
.mrow--mine .mrow__mention { color: var(--l-on-primary); text-decoration: underline; }
.mrow mark.hit { background: var(--l-amber); color: var(--l-ink); border-radius: var(--radius-xs); padding: 0 2px; }
.mrow__img-del { position: absolute; top: 4px; right: 4px; z-index: 3; width: 20px; height: 20px; display: grid; place-items: center; border-radius: var(--radius-xs); background: var(--l-surface); color: var(--l-text-dim); opacity: 0; cursor: pointer; }
.mrow__img:hover .mrow__img-del, .mrow__img-del:focus-visible { opacity: 1; }
.mrow__img-del:hover { color: var(--l-danger); }
@media (hover: none) { .mrow__img-del { opacity: 1; } }
</style>
