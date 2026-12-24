package main

// sharePageHTML 是公开分享落地页 /s/{id} 的静态壳(CSP 见 sharePageCSP)。
// 页面数据由同源 /api/share/{id} 拉取;所有用户可控内容在写入 innerHTML 前必须过 esc()。
// 注意:share_page_xss_test.go 对若干字符串(esc 正则、data-open / data-p 事件委托、
// 10 套主题色板、CSP nonce 占位符)有断言,改动时需同步核对。
const sharePageHTML = `<!doctype html><html lang="zh"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<meta name="robots" content="noindex,nofollow">
<meta name="referrer" content="no-referrer">
<title>LinNasPro 分享</title>
<script nonce="__NONCE__">
/* 首帧主题预置(N-W-3 同源):读 localStorage 的 linnas_theme,与 web/ 端 tokens.css
   的 10 套主题 + 跟随系统兜底保持一致;样式与正文渲染前先设 data-theme,避免「先默认后主题」闪烁。
   主题不在白名单则按系统深浅选 blue/cloud。 */
(function(){
  var t=null;
  try{ t=localStorage.getItem('linnas_theme'); }catch(e){}
  var id;
  if(t && t!=='system'){ id=t; }
  else { id=(window.matchMedia&&window.matchMedia('(prefers-color-scheme: dark)').matches)?'blue':'cloud'; }
  document.documentElement.dataset.theme=id;
})();
</script>
<style>
/* 分享落地页:沿用 LinNasPro 卡片式设计语言。
   色板按 data-theme 与 web/ 端 tokens.css 同源(10 套主题 + 跟随系统兜底)。 */
:root{
  color-scheme:light;
  --ink:#F4F6FA; --surface:#FFFFFF; --surface-high:#ECEFF5; --outline:#DCE1EA;
  --text:#12161C; --text-dim:#5A6472; --primary:#285BC8; --on-primary:#FFFFFF;
  --radius-sm:8px; --radius-md:12px; --radius-lg:16px; --radius-pill:999px;
  --sp-2:8px; --sp-3:12px; --sp-4:16px; --sp-5:20px; --sp-6:24px;
  --fs-xs:12px; --fs-sm:13px; --fs-md:15px; --fs-lg:17px; --fs-xl:21px;
  --card-shadow:0 1px 3px rgba(0,0,0,.05);
  --shadow-pop:0 18px 48px rgba(0,0,0,.22);
  --danger:#D14343; --ok:#1E8E5A;
}
/* ---- 主题 1:墨蓝(默认深色,跟随系统深色兜底) ---- */
:root[data-theme='blue']{
  color-scheme:dark;
  --ink:#0B0D11; --surface:#14181F; --surface-high:#1C222C; --outline:#2A323E;
  --text:#E9EDF5; --text-dim:#98A2B3; --primary:#6EA8FE; --on-primary:#071021;
  --card-shadow:none;
  --danger:#FF7A7A; --ok:#79E2B6;
}
/* ---- 主题 2:墨绿(深色) ---- */
:root[data-theme='green']{
  color-scheme:dark;
  --ink:#06100C; --surface:#0E1A15; --surface-high:#15241D; --outline:#23352B;
  --text:#E6F2EB; --text-dim:#8FA79A; --primary:#59D3A6; --on-primary:#04140D;
  --card-shadow:none;
  --danger:#FF8F8F; --ok:#59D3A6;
}
/* ---- 主题 3:琥珀(深色) ---- */
:root[data-theme='amber']{
  color-scheme:dark;
  --ink:#100D08; --surface:#1A150E; --surface-high:#241D13; --outline:#3A2F22;
  --text:#F4EDE1; --text-dim:#B3A491; --primary:#E7B368; --on-primary:#1A1206;
  --card-shadow:none;
  --danger:#FF9A8F; --ok:#E7B368;
}
/* ---- 主题 4:青瓷(浅色) ---- */
:root[data-theme='celadon']{
  color-scheme:light;
  --ink:#E8F1ED; --surface:#FFFFFF; --surface-high:#D9E8E1; --outline:#C6D9D1;
  --text:#0E1A16; --text-dim:#4C615A; --primary:#286C5C; --on-primary:#FFFFFF;
  --card-shadow:0 1px 3px rgba(0,0,0,.06);
  --danger:#C2433C; --ok:#1E8E5A;
}
/* ---- 主题 5:云白(浅色,默认) ---- */
:root[data-theme='cloud']{
  color-scheme:light;
  --ink:#F4F6FA; --surface:#FFFFFF; --surface-high:#ECEFF5; --outline:#DCE1EA;
  --text:#12161C; --text-dim:#5A6472; --primary:#285BC8; --on-primary:#FFFFFF;
  --card-shadow:0 1px 3px rgba(0,0,0,.05);
  --danger:#D14343; --ok:#1E8E5A;
}
/* ---- 主题 6:暖沙(浅色) ---- */
:root[data-theme='sand']{
  color-scheme:light;
  --ink:#FAF6F1; --surface:#FFFFFF; --surface-high:#F1EADF; --outline:#E3D8C8;
  --text:#1B1712; --text-dim:#6B6157; --primary:#A0521B; --on-primary:#FFFFFF;
  --card-shadow:0 1px 3px rgba(0,0,0,.06);
  --danger:#C2433C; --ok:#1E8E5A;
}
/* ---- 主题 7:玫紫(深色) ---- */
:root[data-theme='rose']{
  color-scheme:dark;
  --ink:#120B14; --surface:#1B1220; --surface-high:#251A2E; --outline:#38283F;
  --text:#F1E8F5; --text-dim:#A791B0; --primary:#C08BD9; --on-primary:#160A1E;
  --card-shadow:none;
  --danger:#FF8FA3; --ok:#C08BD9;
}
/* ---- 主题 8:深湖(深色) ---- */
:root[data-theme='teal']{
  color-scheme:dark;
  --ink:#07131A; --surface:#0E1D24; --surface-high:#152831; --outline:#24404C;
  --text:#E3F2F5; --text-dim:#8AA9B2; --primary:#4FB8C9; --on-primary:#051219;
  --card-shadow:none;
  --danger:#FF8F8F; --ok:#4FB8C9;
}
/* ---- 主题 9:丁香(浅色) ---- */
:root[data-theme='lilac']{
  color-scheme:light;
  --ink:#F5F4FA; --surface:#FFFFFF; --surface-high:#ECEAF6; --outline:#D8D5EC;
  --text:#1A1626; --text-dim:#605C74; --primary:#6050E2; --on-primary:#FFFFFF;
  --card-shadow:0 1px 3px rgba(0,0,0,.05);
  --danger:#C2433C; --ok:#1E8E5A;
}
/* ---- 主题 10:桃粉(浅色) ---- */
:root[data-theme='blush']{
  color-scheme:light;
  --ink:#FAF1F3; --surface:#FFFFFF; --surface-high:#F5E2E7; --outline:#E4C6CD;
  --text:#241519; --text-dim:#6E5A5F; --primary:#A93D55; --on-primary:#FFFFFF;
  --card-shadow:0 1px 3px rgba(0,0,0,.05);
  --danger:#C2433C; --ok:#1E8E5A;
}
*{box-sizing:border-box}
html,body{min-height:100%}
body{margin:0;font-family:system-ui,-apple-system,"Segoe UI",Roboto,"PingFang SC","Microsoft YaHei",sans-serif;background:var(--ink);color:var(--text);min-height:100vh;-webkit-font-smoothing:antialiased;line-height:1.5}
a{color:var(--primary);text-decoration:none}
button,input,select{font:inherit;color:inherit}
button{cursor:pointer}
.ic{flex:none;vertical-align:middle}
.bg{position:fixed;inset:0;overflow:hidden;pointer-events:none;z-index:0}
.bg i{position:absolute;border-radius:50%;filter:blur(70px);opacity:.55}
.bg i:first-child{width:440px;height:440px;left:-140px;top:-180px;background:var(--surface-high);background:color-mix(in srgb,var(--primary) 20%,transparent)}
.bg i:last-child{width:360px;height:360px;right:-120px;top:140px;background:var(--surface-high);background:color-mix(in srgb,var(--primary) 10%,transparent)}
.wrap{position:relative;z-index:1;max-width:960px;margin:0 auto;padding:26px 16px 48px}
.head{display:flex;align-items:center;justify-content:space-between;gap:12px;margin-bottom:18px}
.brand{display:flex;align-items:center;gap:11px;min-width:0}
.logo{width:38px;height:38px;border-radius:var(--radius-md);display:grid;place-items:center;background:var(--primary);color:var(--on-primary);font-weight:800;font-size:19px;flex:none}
.title{font-weight:700;font-size:var(--fs-lg);letter-spacing:.2px;line-height:1.25}
.subtitle{color:var(--text-dim);font-size:var(--fs-xs);margin-top:1px}
.shead{display:inline-flex;align-items:center;gap:5px;padding:5px 11px;border-radius:var(--radius-pill);border:1px solid var(--outline);background:var(--surface);color:var(--text-dim);font-size:var(--fs-xs);white-space:nowrap;flex:none}
.shead .ic{color:var(--ok)}
.app{background:var(--surface);border:1px solid var(--outline);border-radius:var(--radius-lg);box-shadow:var(--card-shadow);overflow:hidden;min-height:220px}
.foot{margin-top:18px;text-align:center;color:var(--text-dim);font-size:var(--fs-xs);line-height:1.6}
/* ---- 顶部信息区 ---- */
.cover{position:relative;height:200px;overflow:hidden;background:var(--surface-high)}
.cover__img{display:block;width:100%;height:100%;object-fit:cover}
.cover::after{content:"";position:absolute;inset:0;background:linear-gradient(180deg,rgba(0,0,0,.20),rgba(0,0,0,0) 45%,var(--surface));background:linear-gradient(180deg,rgba(0,0,0,.20),transparent 45%,var(--surface))}
.hero{padding:20px 22px 16px;border-bottom:1px solid var(--outline);background:var(--surface);background:linear-gradient(180deg,color-mix(in srgb,var(--primary) 5%,var(--surface)),var(--surface) 82%)}
.hero--cover{padding-top:14px;background:var(--surface)}
.hero__brand{margin:0;font-size:var(--fs-lg);font-weight:700;line-height:1.3;word-break:break-word;color:var(--text)}
.hero__top{display:flex;align-items:center;gap:13px;min-width:0}
.hero__ic{width:46px;height:46px;border-radius:var(--radius-md);display:grid;place-items:center;flex:none;background:var(--surface-high);color:var(--text-dim)}
.hero__main{min-width:0;flex:1 1 auto}
.hero__name{margin:0;font-size:var(--fs-xl);font-weight:700;line-height:1.3;word-break:break-word;color:var(--text)}
.hero__sub{margin-top:3px;color:var(--text-dim);font-size:var(--fs-sm);font-variant-numeric:tabular-nums;word-break:break-word}
.chips{display:flex;flex-wrap:wrap;gap:6px;margin-top:12px}
.chip{display:inline-flex;align-items:center;gap:5px;padding:4px 10px;border-radius:var(--radius-pill);background:var(--surface-high);border:1px solid var(--outline);color:var(--text-dim);font-size:var(--fs-xs);line-height:1.4;white-space:nowrap}
.chip .ic{opacity:.85}
.chip--danger{color:var(--danger);border-color:var(--outline);border-color:color-mix(in srgb,var(--danger) 35%,var(--outline))}
/* ---- 文件类型色块(浅/深主题通用:色相 + 主题表面混合) ---- */
.ico{width:38px;height:38px;border-radius:var(--radius-sm);display:grid;place-items:center;flex:none}
.ico--folder{background:var(--surface-high);background:color-mix(in srgb,var(--primary) 14%,var(--surface-high));color:var(--primary)}
.ico--video{background:var(--surface-high);background:color-mix(in srgb,#5B8DEF 18%,var(--surface-high));color:#5B8DEF}
.ico--image{background:var(--surface-high);background:color-mix(in srgb,#2FA98C 18%,var(--surface-high));color:#2FA98C}
.ico--audio{background:var(--surface-high);background:color-mix(in srgb,#B070E8 18%,var(--surface-high));color:#B070E8}
.ico--doc{background:var(--surface-high);background:color-mix(in srgb,#E0962F 18%,var(--surface-high));color:#E0962F}
.ico--archive{background:var(--surface-high);background:color-mix(in srgb,#8C7CF0 18%,var(--surface-high));color:#8C7CF0}
.ico--other{background:var(--surface-high);color:var(--text-dim)}
/* ---- 目录工具条 ---- */
.tools{display:flex;align-items:center;gap:10px;flex-wrap:wrap;padding:14px 22px 0}
.search{flex:1 1 220px;display:flex;align-items:center;gap:8px;min-width:0;height:38px;padding:0 12px;border:1px solid var(--outline);border-radius:var(--radius-md);background:var(--surface);color:var(--text-dim);transition:border-color .15s ease,box-shadow .15s ease}
.search:focus-within{border-color:var(--primary);box-shadow:0 0 0 3px rgba(40,91,200,.14);box-shadow:0 0 0 3px color-mix(in srgb,var(--primary) 16%,transparent)}
.search input{flex:1;min-width:0;border:0;outline:0;background:transparent;color:var(--text);font-size:var(--fs-sm);height:100%}
.search input::placeholder{color:var(--text-dim)}
.kindchips{display:flex;gap:6px;flex-wrap:nowrap;overflow-x:auto;max-width:100%;scrollbar-width:none;padding:2px 0}
.kindchips::-webkit-scrollbar{display:none}
.tchip{flex:none;display:inline-flex;align-items:center;gap:5px;height:32px;padding:0 12px;border-radius:var(--radius-pill);border:1px solid var(--outline);background:var(--surface);color:var(--text-dim);font-size:var(--fs-xs);font-weight:500;white-space:nowrap;transition:background-color .15s ease,color .15s ease,border-color .15s ease}
.tchip b{font-weight:600;font-variant-numeric:tabular-nums;opacity:.72}
.tchip:hover{border-color:var(--outline);border-color:color-mix(in srgb,var(--primary) 40%,var(--outline));color:var(--text)}
.tchip.is-on{background:var(--primary);color:var(--on-primary);border-color:var(--primary)}
.tchip.is-on b{opacity:.85}
.sort{flex:none;height:34px;padding:0 10px;border:1px solid var(--outline);border-radius:var(--radius-md);background:var(--surface);color:var(--text);font-size:var(--fs-xs);outline:0;cursor:pointer;max-width:130px}
.sort:focus{border-color:var(--primary)}
/* ---- 面包屑 ---- */
.crumbs{display:flex;align-items:center;flex-wrap:wrap;gap:2px 4px;padding:12px 22px 2px;font-size:var(--fs-xs);color:var(--text-dim);min-height:22px}
.crumbs__count{margin-left:auto;color:var(--text-dim);font-variant-numeric:tabular-nums;padding:0 4px;white-space:nowrap}
.crumb{display:inline-flex;align-items:center;gap:4px;padding:4px 8px;border-radius:var(--radius-sm);color:var(--text-dim);max-width:220px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;transition:background-color .15s ease,color .15s ease}
.crumb:hover{background:var(--surface-high);color:var(--text)}
.crumb--cur{color:var(--text);font-weight:600;background:transparent;pointer-events:none}
.crumb__sep{opacity:.5;user-select:none}
.upbtn{display:inline-flex;align-items:center;gap:3px;margin-right:4px;padding:5px 10px 5px 6px;border:1px solid var(--outline);border-radius:var(--radius-pill);background:var(--surface);color:var(--text);font-size:var(--fs-xs);font-weight:500;white-space:nowrap;transition:border-color .15s ease,color .15s ease}
.upbtn:hover{border-color:var(--primary);color:var(--primary)}
/* ---- 条目列表 ---- */
.listwrap{padding:8px 14px 14px}
.list{display:flex;flex-direction:column;gap:4px}
.item{display:flex;align-items:center;gap:10px;min-height:52px;padding:7px 10px;border-radius:var(--radius-md);border:1px solid transparent;background:transparent;color:inherit;text-decoration:none;transition:background-color .15s ease,border-color .15s ease,transform .12s ease}
.item:hover{background:var(--surface-high);background:color-mix(in srgb,var(--primary) 5%,var(--surface-high));border-color:var(--outline)}
.item:active{transform:scale(.995)}
.item__main{display:flex;align-items:center;gap:12px;flex:1 1 auto;min-width:0;padding:0;border:0;background:transparent;color:inherit;text-align:left;text-decoration:none}
button.item__main{width:100%}
.item__txt{display:flex;flex-direction:column;gap:2px;min-width:0;flex:1 1 auto}
.item__name{font-size:var(--fs-sm);font-weight:500;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;color:var(--text)}
.item__meta{font-size:var(--fs-xs);color:var(--text-dim);font-variant-numeric:tabular-nums;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.item__chev{color:var(--text-dim);opacity:.7;flex:none}
.item__acts{display:flex;align-items:center;gap:6px;flex:none}
.ibtn{display:inline-grid;place-items:center;width:34px;height:34px;border:1px solid var(--outline);border-radius:var(--radius-sm);background:var(--surface);color:var(--text-dim);text-decoration:none;transition:color .15s ease,border-color .15s ease}
.ibtn:hover{color:var(--primary);border-color:var(--primary)}
/* ---- 按钮 ---- */
.btn{display:inline-flex;align-items:center;justify-content:center;gap:7px;height:40px;padding:0 16px;border:1px solid transparent;border-radius:var(--radius-md);background:var(--primary);color:var(--on-primary);font-size:var(--fs-sm);font-weight:600;text-decoration:none;white-space:nowrap;cursor:pointer;transition:filter .15s ease,transform .12s ease,background-color .15s ease,border-color .15s ease,color .15s ease}
.btn:hover{filter:brightness(1.06)}
.btn:active{transform:scale(.97)}
.btn:disabled,.btn.is-busy{opacity:.55;cursor:not-allowed;filter:none;pointer-events:none}
.btn--ghost{background:var(--surface-high);color:var(--text);border-color:var(--outline)}
.btn--ghost:hover{filter:none;border-color:var(--primary);color:var(--primary)}
.btn--sm{height:34px;padding:0 12px;font-size:var(--fs-xs);border-radius:var(--radius-sm)}
.btn--lg{height:46px;padding:0 22px;font-size:var(--fs-md)}
/* ---- 文件舞台 ---- */
.stage{padding:16px 22px 0}
.stage__video{display:block;width:100%;max-height:68vh;border-radius:var(--radius-md);background:#000;outline:0}
.stage--img{display:grid;place-items:center;margin:16px 22px 0;padding:12px;min-height:180px;border-radius:var(--radius-md);background:var(--ink);background:color-mix(in srgb,#000 18%,var(--ink))}
.stage__img{display:block;max-width:100%;max-height:66vh;border-radius:var(--radius-sm);object-fit:contain}
.stage--audio{display:flex;flex-direction:column;align-items:center;gap:14px;padding:30px 22px 8px}
.audioart{width:96px;height:96px;border-radius:26px;display:grid;place-items:center;background:var(--surface-high);background:linear-gradient(140deg,color-mix(in srgb,#B070E8 26%,var(--surface-high)),var(--surface-high));color:#B070E8}
.stage__audio{width:100%;max-width:440px}
.stage--doc{display:flex;flex-direction:column;align-items:center;gap:10px;padding:42px 22px 10px;color:var(--text-dim);text-align:center}
.docbig{width:84px;height:84px;border-radius:var(--radius-lg);display:grid;place-items:center}
.stage--doc p{margin:0;font-size:var(--fs-sm);max-width:320px;line-height:1.6}
.actions{display:flex;align-items:center;flex-wrap:wrap;gap:10px;padding:18px 22px 22px}
.actions--file{padding-top:16px}
.notice{display:flex;align-items:flex-start;gap:8px;margin:0 22px 14px;padding:10px 12px;border-radius:var(--radius-md);font-size:var(--fs-sm);line-height:1.5;border:1px solid var(--outline)}
.notice .ic{margin-top:2px}
.notice--err{color:var(--danger);background:var(--surface-high);background:color-mix(in srgb,var(--danger) 9%,var(--surface));border-color:var(--outline);border-color:color-mix(in srgb,var(--danger) 30%,var(--outline))}
/* ---- 空态 / 加载 / 失败态 ---- */
.empty{display:flex;flex-direction:column;align-items:center;gap:8px;padding:46px 20px 50px;color:var(--text-dim);text-align:center}
.empty__ic{width:54px;height:54px;border-radius:var(--radius-lg);display:grid;place-items:center;background:var(--surface-high);color:var(--text-dim)}
.empty__t{font-size:var(--fs-md);font-weight:600;color:var(--text)}
.empty__s{font-size:var(--fs-sm);max-width:320px;line-height:1.6}
.empty .btn{margin-top:6px}
.state{display:flex;flex-direction:column;align-items:center;justify-content:center;gap:10px;padding:64px 24px;text-align:center}
.state__ic{width:60px;height:60px;border-radius:var(--radius-lg);display:grid;place-items:center;background:var(--surface-high);color:var(--text-dim)}
.state--err .state__ic{color:var(--danger);background:var(--surface-high);background:color-mix(in srgb,var(--danger) 10%,var(--surface))}
.state__t{font-size:var(--fs-lg);font-weight:700;margin:0;color:var(--text)}
.state__s{margin:0;color:var(--text-dim);font-size:var(--fs-sm);line-height:1.6;max-width:360px;word-break:break-word}
.state .btn{margin-top:6px}
.spin{width:22px;height:22px;border:2px solid var(--outline);border-top-color:var(--primary);border-radius:50%;animation:sp .8s linear infinite}
@keyframes sp{to{transform:rotate(360deg)}}
/* ---- 密码门 ---- */
.gate{display:flex;flex-direction:column;align-items:center;text-align:center;padding:44px 24px 40px;max-width:420px;margin:0 auto}
.gate__ic{width:60px;height:60px;border-radius:var(--radius-lg);display:grid;place-items:center;background:var(--surface-high);background:color-mix(in srgb,var(--primary) 12%,var(--surface));color:var(--primary);margin-bottom:14px}
.gate__name{font-size:var(--fs-xl);font-weight:700;margin:0;word-break:break-word;max-width:100%}
.gate__sub{color:var(--text-dim);font-size:var(--fs-sm);margin:6px 0 0;line-height:1.6}
.gate__form{display:flex;flex-direction:column;gap:10px;width:100%;margin-top:20px;text-align:left}
.pwin{position:relative;display:flex;align-items:center}
.gate__in{width:100%;height:46px;padding:0 60px 0 14px;border:1px solid var(--outline);border-radius:var(--radius-md);background:var(--surface);color:var(--text);font-size:var(--fs-md);outline:0;transition:border-color .15s ease,box-shadow .15s ease}
.gate__in:focus{border-color:var(--primary);box-shadow:0 0 0 3px rgba(40,91,200,.14);box-shadow:0 0 0 3px color-mix(in srgb,var(--primary) 16%,transparent)}
.pwtoggle{position:absolute;right:6px;top:50%;transform:translateY(-50%);height:32px;padding:0 10px;border:0;border-radius:var(--radius-sm);background:transparent;color:var(--text-dim);font-size:var(--fs-xs)}
.pwtoggle:hover{color:var(--primary)}
.gate__err { display: none; padding-left: 2px; color: var(--danger); font-size: var(--fs-xs); line-height: 1.4; }
.gate__err.is-on { display: block; }
.gate__btn{width:100%}
.gate__tip{display:inline-flex;align-items:center;gap:5px;margin:16px 0 0;color:var(--text-dim);font-size:var(--fs-xs)}
/* ---- 预览浮层 ---- */
.pv{position:fixed;inset:0;z-index:100;display:flex;align-items:center;justify-content:center;padding:18px}
.pv__mask{position:absolute;inset:0;background:rgba(0,0,0,.62);background:color-mix(in srgb,#000 68%,transparent)}
.pv__panel{position:relative;z-index:1;display:flex;flex-direction:column;width:min(100%,980px);max-height:min(92vh,860px);border-radius:var(--radius-lg);background:var(--surface);border:1px solid var(--outline);box-shadow:var(--shadow-pop);overflow:hidden}
.pv__head{display:flex;align-items:center;justify-content:space-between;gap:12px;padding:10px 10px 10px 16px;border-bottom:1px solid var(--outline);min-height:48px}
.pv__name{font-size:var(--fs-sm);font-weight:600;min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.pv__x{display:grid;place-items:center;width:34px;height:34px;border:0;border-radius:var(--radius-sm);background:transparent;color:var(--text-dim);flex:none}
.pv__x:hover{background:var(--surface-high);color:var(--text)}
.pv__body{display:flex;align-items:center;justify-content:center;background:#000;min-height:160px;overflow:auto}
.pv__media{display:block;max-width:100%;max-height:calc(92vh - 70px);background:#000}
.pv__img{object-fit:contain}
.pv__audio{display:flex;flex-direction:column;align-items:center;gap:16px;padding:34px 22px;background:var(--surface);width:100%}
.pv__audio audio{width:min(100%,440px);background:transparent;max-height:none}
.pv__err{display:flex;flex-direction:column;align-items:center;gap:8px;padding:44px 22px;color:#E8ECF3;font-size:var(--fs-sm);text-align:center}
/* ---- 轻提示 ---- */
.toast{position:fixed;left:50%;bottom:28px;z-index:200;transform:translate(-50%,12px);max-width:calc(100vw - 32px);padding:9px 16px;border-radius:var(--radius-pill);background:var(--text);color:var(--surface);font-size:var(--fs-sm);border:1px solid var(--outline);box-shadow:var(--shadow-pop);opacity:0;pointer-events:none;transition:opacity .2s ease,transform .2s ease;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.toast.is-on{opacity:1;transform:translate(-50%,0)}
.toast--err{outline:2px solid var(--danger);outline-offset:-2px}
@media (max-width:720px){
  .wrap{padding:16px 10px 36px}
  .head{margin-bottom:12px;padding:0 4px}
  .shead{display:none}
  .cover{height:160px}
  .hero{padding:16px 14px 13px}
  .hero__ic{width:42px;height:42px}
  .hero__name{font-size:var(--fs-lg)}
  .tools{padding:12px 12px 0;gap:8px}
  .search{flex:1 1 100%}
  .kindchips{order:3;width:100%}
  .sort{margin-left:auto}
  .crumbs{padding:10px 14px 0}
  .listwrap{padding:6px 6px 10px}
  .item{gap:6px;padding:7px 8px;min-height:56px}
  .item__main{gap:10px}
  .ico{width:36px;height:36px}
  .item__acts{gap:4px}
  .item__acts .btn--sm{padding:0 10px}
  .stage{padding:12px 12px 0}
  .stage--img{margin:12px 12px 0;padding:8px}
  .actions{padding:14px 14px 16px}
  .actions .btn{flex:1 1 auto}
  .notice{margin:0 12px 12px}
  .gate{padding:34px 18px 30px}
  .pv{padding:0}
  .pv__panel{width:100%;height:100%;max-height:100vh;border-radius:0;border:0}
  .pv__media{max-height:calc(100vh - 62px)}
}
</style></head><body>
<div class="bg" aria-hidden="true"><i></i><i></i></div>
<div class="wrap">
<header class="head">
  <div class="brand"><div class="logo" id="blogo">L</div><div><div class="title" id="btitle">LinNasPro 分享</div><div class="subtitle" id="bsub">本地云盘 · 安全分享</div></div></div>
  <span class="shead"><svg class="ic" width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 3l7 3v6c0 4.2-2.9 7.6-7 9-4.1-1.4-7-4.8-7-9V6z"/><path d="M9.2 12.2l2 2 3.6-3.9"/></svg>安全分享 · 下载走一次性票据</span>
</header>
<main id="app" class="app" aria-live="polite"><div class="state"><span class="spin"></span><p class="state__s">正在加载…</p></div></main>
<footer class="foot">由 LinNasPro 本地云盘提供 · 链接仅限分享者授权范围内访问</footer>
</div>
<script nonce="__NONCE__">
const ID="__ID__";
const app=document.getElementById("app");
let pw=new URLSearchParams(location.search).get("pw")||"";
let pwTried=!!pw;
let dlBusy=false;
let loadSeq=0;
let state=null;
let dirState={entries:[],q:"",kind:"all",sort:"name-asc",p:"",d:null};
let noteTimer=null;
const VIDEO=["mp4","webm","mkv","mov","m4v","avi","flv","wmv","ts","mpg","mpeg","3gp"];
const AUDIO=["mp3","aac","m4a","flac","wav","ogg","opus","wma","ape"];
const IMAGE=["jpg","jpeg","png","gif","webp","bmp","avif","heic","heif","svg","ico"];
const DOC=["txt","md","pdf","doc","docx","xls","xlsx","ppt","pptx","csv","json","xml","html","srt","ass","vtt","log"];
const ARCHIVE=["zip","rar","7z","tar","gz","bz2","xz"];
const ICON={
  folder:'<path d="M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"/>',
  video:'<rect x="3" y="6" width="18" height="12" rx="2"/><path d="M10 9.5l5 2.5-5 2.5z"/>',
  image:'<rect x="3" y="4" width="18" height="16" rx="2"/><circle cx="8.5" cy="9.5" r="1.5"/><path d="M3 17l5-5 4 4 3-3 6 6"/>',
  music:'<path d="M9 18V6l11-2v12"/><circle cx="6" cy="18" r="3"/><circle cx="17" cy="16" r="3"/>',
  doc:'<path d="M6 3h8l4 4v14H6z"/><path d="M14 3v4h4"/><path d="M9 12h6M9 16h6"/>',
  archive:'<path d="M4 4h16v4H4z"/><path d="M6 8v12h12V8"/><path d="M10 12h4"/>',
  file:'<path d="M6 3h8l4 4v14H6z"/><path d="M14 3v4h4"/>',
  lock:'<rect x="5" y="11" width="14" height="9" rx="2"/><path d="M8 11V8a4 4 0 0 1 8 0v3"/>',
  shield:'<path d="M12 3l7 3v6c0 4.2-2.9 7.6-7 9-4.1-1.4-7-4.8-7-9V6z"/><path d="M9.2 12.2l2 2 3.6-3.9"/>',
  alert:'<path d="M12 3l9 16H3z"/><path d="M12 9v4M12 17h.01"/>',
  info:'<circle cx="12" cy="12" r="9"/><path d="M12 11v5M12 8h.01"/>',
  download:'<path d="M12 4v11M6 11l6 6 6-6"/><path d="M4 20h16"/>',
  search:'<circle cx="11" cy="11" r="7"/><path d="M20 20l-3.5-3.5"/>',
  x:'<path d="M18 6L6 18M6 6l12 12"/>',
  eye:'<path d="M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7-10-7-10-7z"/><circle cx="12" cy="12" r="3"/>',
  link:'<path d="M10 13a5 5 0 0 0 7.5.5l3-3a5 5 0 0 0-7-7l-1.7 1.7"/><path d="M14 11a5 5 0 0 0-7.5-.5l-3 3a5 5 0 0 0 7 7l1.7-1.7"/>',
  clock:'<circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/>',
  right:'<path d="M9 6l6 6-6 6"/>',
  left:'<path d="M15 18l-6-6 6-6"/>',
  refresh:'<path d="M21 12a9 9 0 1 1-3-6.7M21 4v5h-5"/>'
};
const KIND_LABEL={folder:"文件夹",video:"视频",image:"图片",audio:"音频",doc:"文档",archive:"压缩包",other:"文件"};
const KIND_ICON={folder:"folder",video:"video",image:"image",audio:"music",doc:"doc",archive:"archive",other:"file"};
const FILTERS=[{k:"folder",label:"文件夹"},{k:"video",label:"视频"},{k:"image",label:"图片"},{k:"audio",label:"音频"},{k:"doc",label:"文档"},{k:"other",label:"其他"}];
function svg(n,s){return '<svg class="ic" width="'+s+'" height="'+s+'" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">'+(ICON[n]||ICON.file)+'</svg>'}
function esc(s){return String(s).replace(/[&<>"']/g,c=>({"&":"&amp;","<":"&lt;",">":"&gt;",'"':"&quot;","'":"&#39;"}[c]))}
function pad(n){return n<10?"0"+n:""+n}
function fmtSize(n){if(n==null)return"";const u=["B","KB","MB","GB","TB"];let i=0,v=n;while(v>=1024&&i<u.length-1){v/=1024;i++}return (v>=100||i===0?Math.round(v):v.toFixed(1))+" "+u[i]}
function fmtDT(sec){if(!sec)return"";const d=new Date(sec*1000);return d.getFullYear()+"-"+pad(d.getMonth()+1)+"-"+pad(d.getDate())+" "+pad(d.getHours())+":"+pad(d.getMinutes())}
function ext(n){const i=n.lastIndexOf(".");return i<0?"":n.slice(i+1).toLowerCase()}
function kindOf(n){const e=ext(n);if(VIDEO.indexOf(e)>=0)return "video";if(IMAGE.indexOf(e)>=0)return "image";if(AUDIO.indexOf(e)>=0)return "audio";if(DOC.indexOf(e)>=0)return "doc";if(ARCHIVE.indexOf(e)>=0)return "archive";return "other"}
function groupOf(it){if(it.isDir)return "folder";const k=kindOf(it.name);if(k==="video"||k==="image"||k==="audio"||k==="doc")return k;return "other"}
function baseName(p){const a=String(p||"").split("/");return a[a.length-1]||p||""}
function qs(p){return "pw="+encodeURIComponent(pw)+(p?("&p="+encodeURIComponent(p)):"")}
function rawUrl(p){return "/api/share/"+ID+"/raw?"+qs(p)}
function note(msg,kind){
  let el=document.getElementById("toast");
  if(!el){el=document.createElement("div");el.id="toast";el.className="toast";document.body.appendChild(el)}
  el.textContent=msg;el.className="toast toast--"+(kind||"ok")+" is-on";
  if(noteTimer)clearTimeout(noteTimer);
  noteTimer=setTimeout(()=>{el.classList.remove("is-on")},2600);
}
function loadingHTML(text){return '<div class="state"><span class="spin"></span><p class="state__s">'+esc(text||"正在加载…")+'</p></div>'}
function stateHTML(icon,title,text,action){return '<div class="state state--err"><div class="state__ic">'+svg(icon,28)+'</div><h2 class="state__t">'+esc(title)+'</h2><p class="state__s">'+esc(text)+'</p>'+(action||'')+'</div>'}
function chipList(d){
  const out=[];
  if(d.expiresAt){out.push({i:"clock",t:"有效期至 "+fmtDT(d.expiresAt)})}else{out.push({i:"clock",t:"长期有效"})}
  if(d.oneTime&&!d.usedUp){out.push({i:"download",t:"单次链接 · 下载 1 次后失效",danger:true})}
  else if(d.maxDownloads>0){const left=Math.max(0,Number(d.remaining)||0);out.push({i:"download",t:left>0?("剩余 "+left+" / "+d.maxDownloads+" 次下载"):"下载次数已用完",danger:left<=0})}
  if(!d.allowDownload&&!d.usedUp){out.push({i:"eye",t:"仅在线预览 · 禁止下载"})}
  if(d.password){out.push({i:"lock",t:"已通过密码验证"})}
  return out.map(x=>'<span class="chip'+(x.danger?" chip--danger":"")+'">'+svg(x.i,13)+'<span>'+esc(x.t)+'</span></span>').join('');
}
function applyBrand(d){
  const t=d&&d.brandTitle?String(d.brandTitle).trim():"";
  const s=d&&d.brandTagline?String(d.brandTagline).trim():"";
  const bt=document.getElementById("btitle"),bs=document.getElementById("bsub"),bl=document.getElementById("blogo");
  if(bt)bt.textContent=t||"LinNasPro 分享";
  if(bs)bs.textContent=s||"本地云盘 · 安全分享";
  if(bl)bl.textContent=(t||"LinNasPro").charAt(0).toUpperCase()||"L";
  document.title=((d&&d.name)?d.name+" · ":"")+((t||"LinNasPro")+" 分享");
}
function coverHTML(d){
  if(!d||!d.cover)return "";
  const src=d.cover+"?pw="+encodeURIComponent(pw);
  return '<div class="cover" id="coverbox"><img class="cover__img" src="'+esc(src)+'" alt="" decoding="async"></div>';
}
function heroHTML(d,p){
  const k=d.isDir?"folder":kindOf(d.name);
  let sub="";
  if(d.isDir){sub="共享文件夹 · 共 "+((d.entries||[]).length)+" 项"}
  else{sub=KIND_LABEL[k]||"文件";if(d.size!=null)sub+=" · "+fmtSize(d.size);if(d.modTime)sub+=" · "+fmtDT(d.modTime)}
  const brand=d.brandTitle?'<div class="hero__brand">'+esc(d.brandTitle)+'</div>':"";
  return '<div class="hero'+(d.cover?' hero--cover':'')+'"><div class="hero__top">'
    +'<span class="hero__ic ico ico--'+k+'">'+svg(KIND_ICON[k]||"file",24)+'</span>'
    +'<div class="hero__main">'+brand+'<h1 class="hero__name">'+esc(d.name||"分享")+'</h1><div class="hero__sub">'+esc(sub)+'</div></div>'
    +'</div><div class="chips" id="hchips">'+chipList(d)+'</div></div>';
}
function refreshHeroChips(){
  const el=document.getElementById("hchips");
  if(el&&state&&state.d)el.innerHTML=chipList(state.d);
  if(state&&state.d&&state.d.usedUp){
    app.querySelectorAll("[data-p]").forEach(b=>{b.disabled=true;b.title=state.d.usedUp});
  }
}
function bindCommon(){
  app.querySelectorAll("[data-open]").forEach(a=>{a.onclick=(ev)=>{ev.preventDefault();load(a.getAttribute("data-open")||"")}});
  app.querySelectorAll("[data-p]").forEach(a=>{a.onclick=(ev)=>{ev.preventDefault();dl(a.getAttribute("data-p")||"",a)}});
  app.querySelectorAll("[data-pv]").forEach(a=>{a.onclick=(ev)=>{ev.preventDefault();openPreview(a.getAttribute("data-pv")||"")}});
  app.querySelectorAll("[data-retry]").forEach(a=>{a.onclick=(ev)=>{ev.preventDefault();load(a.getAttribute("data-retry")||"")}});
  app.querySelectorAll("[data-reload]").forEach(a=>{a.onclick=(ev)=>{ev.preventDefault();load(state&&state.p?state.p:"")}});
  app.querySelectorAll("[data-clear-filter]").forEach(a=>{a.onclick=(ev)=>{ev.preventDefault();clearFilter()}});
  app.querySelectorAll(".cover__img").forEach(im=>{im.onerror=()=>{const c=document.getElementById("coverbox");if(c)c.style.display="none"};if(im.complete&&im.naturalWidth===0){const c=document.getElementById("coverbox");if(c)c.style.display="none"}});
}
async function load(p,fromGate){
  p=p||"";
  const seq=++loadSeq;
  closePreview();
  app.innerHTML=loadingHTML(p?"正在打开文件夹…":"正在加载分享…");
  let r=null,d=null;
  try{
    r=await fetch("/api/share/"+ID+"?"+qs(p),{headers:{"Accept":"application/json"}});
    try{d=await r.json()}catch(e){d=null}
  }catch(e){
    if(seq!==loadSeq)return;
    renderFatal("network","网络连接失败","请检查网络后重试。",p,true);
    return;
  }
  if(seq!==loadSeq)return;
  if(!d||typeof d!=="object"){
    renderFatal("alert","服务暂时不可用","返回内容无法解析(HTTP "+r.status+")。",p,r.status>=500||r.status===429);
    return;
  }
  if(d.needPassword){
    if(fromGate)pwTried=true;
    askPw(d,p);
    return;
  }
  if(d.error||!r.ok){
    const msg=d.error||("请求失败(HTTP "+r.status+")");
    if(r.status===429){renderFatal("shield","访问过于频繁","请稍等片刻再试。",p,false)}
    else if(r.status===404){renderFatal("alert","无法打开分享",msg,p,false)}
    else if(r.status===403){renderFatal("lock","分享链接已失效",msg,p,false)}
    else{renderFatal("alert","无法打开分享",msg,p,true)}
    return;
  }
  pwTried=false;
  if(pw&&location.search){try{history.replaceState(null,"",location.pathname)}catch(e){}}
  applyBrand(d);
  state={d:d,p:p};
  if(d.isDir){renderDir(d,p)}else{renderFile(d,p)}
}
function renderFatal(icon,title,text,p,retry){
  state=null;
  const act=retry?'<button type="button" class="btn" data-retry="'+esc(p||"")+'">'+svg("refresh",15)+'<span>重试</span></button>':'';
  app.innerHTML=stateHTML(icon,title,text,act);
  bindCommon();
}
function askPw(d,p){
  state={d:d,p:p,gate:true};
  const nm=d&&d.name?d.name:"受保护的分享";
  const kindTxt=d&&d.isDir?"共享文件夹":"共享文件";
  const err=pwTried?"密码不正确，请重新输入":"";
  applyBrand(d);
  app.innerHTML='<div class="gate">'
    +'<div class="gate__ic">'+svg("lock",28)+'</div>'
    +'<h1 class="gate__name">'+esc(nm)+'</h1>'
    +'<p class="gate__sub">'+esc(kindTxt)+' · 此分享已开启访问保护，请输入分享密码</p>'
    +'<form class="gate__form" id="pwform" novalidate>'
    +'<div class="pwin"><input id="pw" class="gate__in" type="password" placeholder="请输入分享密码" autocomplete="off" maxlength="128" aria-label="分享密码"><button type="button" class="pwtoggle" id="pwtoggle">显示</button></div>'
    +'<div class="gate__err'+(err?' is-on':'')+'" id="pwerr" role="alert">'+esc(err)+'</div>'
    +'<button type="submit" class="btn btn--lg gate__btn" id="pwgo">验证并进入</button>'
    +'</form>'
    +'<p class="gate__tip">'+svg("shield",13)+'<span>密码仅用于本次访问验证，不会被保存</span></p>'
    +'</div>';
  const inp=document.getElementById("pw");
  const form=document.getElementById("pwform");
  const errEl=document.getElementById("pwerr");
  const go=document.getElementById("pwgo");
  const tg=document.getElementById("pwtoggle");
  if(inp)inp.focus();
  if(tg)tg.onclick=()=>{const show=inp.type==="password";inp.type=show?"text":"password";tg.textContent=show?"隐藏":"显示";inp.focus()};
  if(inp)inp.oninput=()=>{errEl.classList.remove("is-on");errEl.textContent=""};
  form.onsubmit=(ev)=>{
    ev.preventDefault();
    const v=inp.value;
    if(!v.trim()){errEl.textContent="请输入分享密码";errEl.classList.add("is-on");inp.focus();return}
    pw=v;pwTried=true;go.disabled=true;go.textContent="验证中…";load(p||"",true);
  };
}
function clearFilter(){
  dirState.q="";dirState.kind="all";
  const inp=document.getElementById("dq");if(inp)inp.value="";
  syncChips();refreshList();
}
function groupCounts(){
  const c={};dirState.entries.forEach(it=>{const g=groupOf(it);c[g]=(c[g]||0)+1});
  return {c:c,total:dirState.entries.length};
}
function kindChipsHTML(){
  const cc=groupCounts();
  let h='<button type="button" class="tchip'+(dirState.kind==="all"?" is-on":"")+'" data-kind="all">全部<b>'+cc.total+'</b></button>';
  FILTERS.forEach(f=>{if(cc.c[f.k])h+='<button type="button" class="tchip'+(dirState.kind===f.k?" is-on":"")+'" data-kind="'+f.k+'">'+f.label+'<b>'+cc.c[f.k]+'</b></button>'});
  return h;
}
function syncChips(){
  const box=document.getElementById("kindchips");
  if(!box)return;
  box.innerHTML=kindChipsHTML();
  box.querySelectorAll(".tchip").forEach(b=>{b.onclick=()=>{dirState.kind=b.getAttribute("data-kind")||"all";syncChips();refreshList()}});
}
function sortedEntries(){
  const q=dirState.q.trim().toLowerCase();
  let arr=dirState.entries.filter(it=>{
    if(dirState.kind!=="all"&&groupOf(it)!==dirState.kind)return false;
    if(q&&String(it.name||"").toLowerCase().indexOf(q)<0)return false;
    return true;
  });
  const s=dirState.sort;
  arr=arr.slice().sort((a,b)=>{
    if(a.isDir!==b.isDir)return a.isDir?-1:1;
    if(s==="name-desc")return String(b.name).localeCompare(String(a.name),"zh");
    if(s==="new")return (b.modTime||0)-(a.modTime||0)||String(a.name).localeCompare(String(b.name),"zh");
    if(s==="size")return (b.size||0)-(a.size||0)||String(a.name).localeCompare(String(b.name),"zh");
    return String(a.name).localeCompare(String(b.name),"zh");
  });
  return arr;
}
function rowInner(it,k,meta){
  const m=meta||KIND_LABEL[k]||"";
  return '<span class="ico ico--'+k+'">'+svg(KIND_ICON[k]||"file",19)+'</span>'
    +'<span class="item__txt"><span class="item__name">'+esc(it.name)+'</span><span class="item__meta">'+esc(m)+'</span></span>';
}
function itemHTML(it,p){
  const np=p?(p+"/"+it.name):it.name;
  if(it.isDir){
    return '<a class="item item--dir" href="#" data-open="'+esc(np)+'" title="打开 '+esc(it.name)+'">'+rowInner(it,"folder","文件夹")+'<span class="item__chev">'+svg("right",16)+'</span></a>';
  }
  const k=kindOf(it.name);
  const isMedia=k==="video"||k==="image"||k==="audio";
  let meta=KIND_LABEL[k]||"文件";
  if(it.size!=null)meta+=" · "+fmtSize(it.size);
  if(it.modTime)meta+=" · "+fmtDT(it.modTime);
  const allowDl=!!(state&&state.d&&state.d.allowDownload&&!state.d.usedUp);
  const raw=rawUrl(np);
  const mainOpen=isMedia
    ?'<button type="button" class="item__main" data-pv="'+esc(np)+'" title="点击预览 '+esc(it.name)+'">'+rowInner(it,k,meta)+'</button>'
    :'<a class="item__main" href="'+esc(raw)+'" target="_blank" rel="noopener" title="在新窗口打开 '+esc(it.name)+'">'+rowInner(it,k,meta)+'</a>';
  let acts="";
  if(isMedia)acts+='<button type="button" class="ibtn" data-pv="'+esc(np)+'" title="预览" aria-label="预览 '+esc(it.name)+'">'+svg("eye",16)+'</button>';
  else acts+='<a class="ibtn" href="'+esc(raw)+'" target="_blank" rel="noopener" title="在新窗口打开" aria-label="在新窗口打开 '+esc(it.name)+'">'+svg("link",16)+'</a>';
  if(allowDl)acts+='<button type="button" class="btn btn--sm" data-p="'+esc(np)+'" title="下载 '+esc(it.name)+'" aria-label="下载 '+esc(it.name)+'">'+svg("download",15)+'<span>下载</span></button>';
  return '<div class="item item--file" data-kind="'+k+'">'+mainOpen+'<div class="item__acts">'+acts+'</div></div>';
}
function listHTML(d,p){
  if(!d.entries||!d.entries.length){
    return '<div class="empty"><div class="empty__ic">'+svg("folder",24)+'</div><div class="empty__t">这个文件夹是空的</div><div class="empty__s">分享者还没有在这里放可浏览的内容</div></div>';
  }
  const arr=sortedEntries();
  if(!arr.length){
    return '<div class="empty"><div class="empty__ic">'+svg("search",24)+'</div><div class="empty__t">没有匹配的内容</div><div class="empty__s">试试其他关键词或筛选条件</div><button type="button" class="btn btn--ghost btn--sm" data-clear-filter="1">清除筛选</button></div>';
  }
  return arr.map(it=>itemHTML(it,p)).join("");
}
function countText(){
  const total=dirState.entries.length;
  const arr=sortedEntries();
  if(dirState.q.trim()||dirState.kind!=="all")return "筛选出 "+arr.length+" / "+total+" 项";
  return "共 "+total+" 项";
}
function crumbsHTML(d,p){
  let h="";
  if(p){
    const up=p.split("/").slice(0,-1).join("/");
    h+='<a class="upbtn" href="#" data-open="'+esc(up)+'">'+svg("left",14)+'<span>上一级</span></a>';
  }
  const segs=String(p||"").split("/").filter(Boolean);
  const rootInner=svg("folder",13)+'<span>'+esc(d.name||"分享目录")+'</span>';
  // 当前所在段不用 <a>(避免 pointer-events:none 的「假链接」拦截点击 / 被键盘聚焦)。
  h += segs.length
    ? '<a class="crumb" href="#" data-open="" title="返回分享根目录">'+rootInner+'</a>'
    : '<span class="crumb crumb--cur">'+rootInner+'</span>';
  let acc="";
  segs.forEach((sg,i)=>{
    acc=acc?acc+"/"+sg:sg;
    h+='<span class="crumb__sep">/</span>';
    if(i===segs.length-1)h+='<span class="crumb crumb--cur" title="'+esc(sg)+'">'+esc(sg)+'</span>';
    else h+='<a class="crumb" href="#" data-open="'+esc(acc)+'" title="'+esc(sg)+'">'+esc(sg)+'</a>';
  });
  return h;
}
function bindDir(){
  const inp=document.getElementById("dq");
  if(inp){
    inp.value=dirState.q;
    inp.oninput=()=>{dirState.q=inp.value;refreshList()};
  }
  const sel=document.getElementById("sortsel");
  if(sel){sel.value=dirState.sort;sel.onchange=()=>{dirState.sort=sel.value;refreshList()}}
  syncChips();
}
function refreshList(){
  const box=document.getElementById("listbox");
  if(box&&dirState.d){
    box.innerHTML=listHTML(dirState.d,dirState.p);
    const ct=document.getElementById("dcount");if(ct)ct.textContent=countText();
    bindCommon();
  }
}
function renderDir(d,p){
  state={d:d,p:p};
  dirState={entries:d.entries||[],q:"",kind:"all",sort:"name-asc",p:p,d:d};
  app.innerHTML=coverHTML(d)+heroHTML(d,p)
    +'<div class="tools">'
    +'<label class="search">'+svg("search",16)+'<input id="dq" type="search" placeholder="搜索当前文件夹" autocomplete="off" enterkeyhint="search" aria-label="搜索当前文件夹"></label>'
    +'<div class="kindchips" id="kindchips"></div>'
    +'<select id="sortsel" class="sort" aria-label="排序方式"><option value="name-asc">名称 A→Z</option><option value="name-desc">名称 Z→A</option><option value="new">最近修改</option><option value="size">最大的文件</option></select>'
    +'</div>'
    +'<div class="crumbs" id="crumbs">'+crumbsHTML(d,p)+'<span class="crumbs__count" id="dcount">'+esc(countText())+'</span></div>'
    +'<div class="listwrap"><div class="list" id="listbox">'+listHTML(d,p)+'</div></div>';
  bindCommon();
  bindDir();
}
async function dl(p,btn){
  if(dlBusy)return;
  dlBusy=true;
  if(btn)btn.classList.add("is-busy");
  let ok=false,errMsg="";
  try{
    const r=await fetch("/api/share/"+ID+"/ticket?"+qs(p),{headers:{"Accept":"application/json"}});
    let d=null;try{d=await r.json()}catch(e){d=null}
    if(d&&d.url&&r.ok){
      ok=true;
      location.href=d.url;
      note("下载已开始","ok");
    }else{
      errMsg=(d&&d.error)||"下载失败，请稍后重试";
    }
  }catch(e){errMsg="网络错误，请重试"}
  if(btn)btn.classList.remove("is-busy");
  if(!ok){
    dlBusy=false;
    note(errMsg,"err");
    return;
  }
  if(state&&state.d){
    const d=state.d;
    if(d.oneTime){d.oneTime=false;d.allowDownload=false;d.usedUp="单次链接已下载，链接已失效"}
    else if(d.maxDownloads>0){
      d.downloads=(Number(d.downloads)||0)+1;
      d.remaining=Math.max(0,Number(d.remaining)-1);
      if(d.remaining<=0){d.allowDownload=false;d.usedUp="下载次数已用完，链接已失效"}
    }else{d.downloads=(Number(d.downloads)||0)+1}
    if(!d.isDir){
      renderFile(d,state.p);
    }else{
      refreshHeroChips();
    }
  }
  dlBusy=false;
}
function renderFile(d,p){
  state={d:d,p:p};
  const k=kindOf(d.name);
  const src=rawUrl(p);
  let body="";
  if(d.usedUp){
    body='<div class="notice notice--err">'+svg("info",17)+'<span>'+esc(d.usedUp)+'</span></div>';
  }else if(k==="video"){
    body='<div class="stage"><video class="stage__video" controls autoplay playsinline preload="metadata" src="'+esc(src)+'"></video></div>';
  }else if(k==="image"){
    body='<div class="stage--img"><img class="stage__img" src="'+esc(src)+'" alt="'+esc(d.name)+'" loading="eager" decoding="async"></div>';
  }else if(k==="audio"){
    body='<div class="stage--audio"><span class="audioart">'+svg("music",42)+'</span><audio class="stage__audio" controls preload="metadata" src="'+esc(src)+'"></audio></div>';
  }else{
    body='<div class="stage--doc"><span class="docbig ico ico--'+k+'">'+svg(KIND_ICON[k]||"file",40)+'</span><p>此类型暂不支持在线预览，可'+(d.allowDownload?'下载后查看':'在新窗口打开查看')+'</p></div>';
  }
  const canOpen=!d.usedUp;
  let acts="";
  if(canOpen&&d.allowDownload)acts+='<button type="button" class="btn btn--lg" id="dlbtn">'+svg("download",17)+'<span>下载文件</span></button>';
  if(canOpen)acts+='<a class="btn btn--ghost btn--lg" href="'+esc(src)+'" target="_blank" rel="noopener">'+svg("link",16)+'<span>在新窗口打开</span></a>';
  app.innerHTML=coverHTML(d)+heroHTML(d,p)+body+'<div class="actions actions--file">'+acts+'</div>';
  const b=document.getElementById("dlbtn");
  if(b)b.onclick=()=>dl(p,b);
  const v=app.querySelector("video");
  if(v)v.onerror=()=>{const st=app.querySelector(".stage");if(st)st.innerHTML='<div class="empty"><div class="empty__ic">'+svg("alert",24)+'</div><div class="empty__t">无法播放该视频</div><div class="empty__s">文件可能已被移除，或编码格式不受当前浏览器支持</div></div>'};
  const img=app.querySelector(".stage__img");
  if(img)img.onerror=()=>{const st=app.querySelector(".stage--img");if(st)st.innerHTML='<div class="empty"><div class="empty__ic">'+svg("alert",24)+'</div><div class="empty__t">无法加载图片</div><div class="empty__s">文件可能已被移除</div></div>'};
}
function onPvKey(e){if(e.key==="Escape")closePreview()}
function closePreview(){
  const h=document.getElementById("pv");
  if(h){
    h.querySelectorAll("video,audio").forEach(m=>{try{m.pause();m.removeAttribute("src");m.load()}catch(e){}});
    h.remove();
  }
  document.removeEventListener("keydown",onPvKey);
}
function openPreview(np){
  if(!state||!state.d)return;
  const k=kindOf(np);
  const src=rawUrl(np);
  let body="";
  if(k==="video")body='<video class="pv__media" controls autoplay playsinline preload="metadata" src="'+esc(src)+'"></video>';
  else if(k==="audio")body='<div class="pv__audio"><span class="audioart">'+svg("music",42)+'</span><audio class="pv__media" controls autoplay preload="metadata" src="'+esc(src)+'"></audio></div>';
  else if(k==="image")body='<img class="pv__media pv__img" src="'+esc(src)+'" alt="'+esc(baseName(np))+'">';
  else{window.open(src,"_blank","noopener");return}
  closePreview();
  const host=document.createElement("div");
  host.className="pv";host.id="pv";
  host.innerHTML='<div class="pv__mask" data-close-pv></div><div class="pv__panel" role="dialog" aria-modal="true" aria-label="预览 '+esc(baseName(np))+'"><div class="pv__head"><span class="pv__name">'+esc(baseName(np))+'</span><button type="button" class="pv__x" data-close-pv title="关闭" aria-label="关闭预览">'+svg("x",16)+'</button></div><div class="pv__body">'+body+'</div></div>';
  document.body.appendChild(host);
  host.querySelectorAll("[data-close-pv]").forEach(n=>{n.onclick=(ev)=>{ev.preventDefault();closePreview()}});
  document.addEventListener("keydown",onPvKey);
  const v=host.querySelector("video");
  if(v)v.onerror=()=>{const b=host.querySelector(".pv__body");if(b)b.innerHTML='<div class="pv__err">'+svg("alert",28)+'<p>无法播放该视频，文件可能已被移除或编码不受支持</p></div>'};
  const img=host.querySelector(".pv__img");
  if(img)img.onerror=()=>{const b=host.querySelector(".pv__body");if(b)b.innerHTML='<div class="pv__err">'+svg("alert",28)+'<p>无法加载图片，文件可能已被移除</p></div>'};
}
load("");
</script></body></html>`