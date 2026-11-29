const n=new Intl.Collator("zh-CN",{numeric:!0,sensitivity:"base"});function a(t,r){return n.compare(t,r)}function o(t){return[...t].sort((r,e)=>a(r.name,e.name))}export{a as c,o as s};
