// 多选条的自定义动作类型。
// 单独放一个模块:SFC 的 <script setup> 不能导出类型,而 BrowseView 需要构造这份数据。
export interface SelBarAction {
  /** 动作标识,点击后通过 SelectionBar 的 action 事件回传。 */
  key: string
  label: string
  icon?: string
  variant?: 'primary' | 'tonal' | 'danger' | 'ghost'
  disabled?: boolean
  /** 稳定的 e2e 定位点(文案会随数量变化,不适合当选择器)。 */
  testid?: string
}
