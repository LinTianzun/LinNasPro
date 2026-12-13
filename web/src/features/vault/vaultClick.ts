// 保险箱条目点击意图判定(纯逻辑,便于单测;VaultView 只做事件取值)。
//
// 约定与「我的文件」一致:
// - 鼠标 / 触控板(细指针,有 hover)：单击 = 选中并在右侧显示详情,双击 = 打开;
// - 触摸屏(粗指针,无双击手势)：单击直接打开,避免手机上必须双击才有反应。
//
// 优先看 PointerEvent.pointerType,它最精确(触屏设备外接鼠标时仍是 'mouse',应走选中);
// 浏览器把 click 报成普通 MouseEvent 拿不到 pointerType 时,退回 (pointer: coarse) 媒体查询。

/** 单击是否应直接打开(触摸屏),否则仅选中并展示详情。 */
export function shouldOpenOnClick(pointerType?: string, coarsePointer = false): boolean {
  if (pointerType) return pointerType === 'touch'
  return coarsePointer
}
