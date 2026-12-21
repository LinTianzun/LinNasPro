import{aF as r}from"./index-CCDWzegT.js";const e=r({open:!1,title:"",text:"",confirmText:"确定",cancelText:"取消",danger:!0,resolve:null});function l(n){const t=typeof n=="string"?{title:n.split(`
`)[0],text:n.split(`
`).slice(1).join(`
`)}:n;return e.resolve?.(!1),e.open=!0,e.title=t.title,e.text=t.text??"",e.confirmText=t.confirmText??"确定",e.cancelText=t.cancelText??"取消",e.danger=t.danger??!0,new Promise(o=>{e.resolve=o})}function a(n){e.open=!1;const t=e.resolve;e.resolve=null,t?.(n)}export{l as a,e as c,a as s};
