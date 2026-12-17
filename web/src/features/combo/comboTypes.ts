/**
 * 合集 / 收藏夹两类容器的公共类型。
 *
 * 单独成文件的原因:ComboView.vue、useComboFlat.ts、useComboDrag.ts 三处都要用
 * ComboKind,放在某个组合式里会让别的模块反向依赖它。
 */
export type ComboKind = 'collection' | 'favfolder'
