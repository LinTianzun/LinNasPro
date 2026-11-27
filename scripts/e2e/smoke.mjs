#!/usr/bin/env node
// LinNasPro 浏览器冒烟测试(Vue 3 新 UI)— 零依赖 (Node 内置 fetch / WebSocket / child_process)
// 通过 Chrome DevTools Protocol 驱动本机 Chrome/Edge,对新版管理端做无登录依赖的 DOM 断言。
//
// 目标可以是:
//   - Vite dev server:  node scripts/e2e/smoke.mjs --base=http://localhost:5173/
//   - 部署后的服务端:   node scripts/e2e/smoke.mjs --base=http://127.0.0.1:52700/ui/
//
// 退出码: 全部 PASS -> 0; 任意 FAIL -> 1

import { spawn } from "node:child_process";
import { mkdtempSync, rmSync, existsSync, readFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";

/* ------------------------------------------------------------------ 参数 */

function parseArgs(argv) {
  const out = {
    base: "http://localhost:5173/",
    chrome: "",
    keepOpen: false,
    verbose: false,
  };
  for (const a of argv.slice(2)) {
    if (a === "--keep-open") out.keepOpen = true;
    else if (a === "--verbose" || a === "-v") out.verbose = true;
    else if (a.startsWith("--base=")) out.base = a.slice("--base=".length);
    else if (a.startsWith("--chrome=")) out.chrome = a.slice("--chrome=".length);
    else if (a === "--help" || a === "-h") {
      console.log("用法: node scripts/e2e/smoke.mjs [--base=URL] [--chrome=EXE] [--keep-open] [--verbose]");
      process.exit(0);
    } else {
      console.error(`未知参数: ${a}`);
      process.exit(2);
    }
  }
  if (!out.base.endsWith("/")) out.base += "/";
  return out;
}

const ARGS = parseArgs(process.argv);
const vlog = (...m) => { if (ARGS.verbose) console.error("[verbose]", ...m); };

/* ----------------------------------------------------------- Chrome 探测 */

function findChrome() {
  const candidates = [
    ARGS.chrome,
    process.env.CHROME_PATH,
    "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe",
    "C:\\Program Files (x86)\\Google\\Chrome\\Application\\chrome.exe",
    "C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe",
    "C:\\Program Files\\Microsoft\\Edge\\Application\\msedge.exe",
    "/usr/bin/google-chrome",
    "/usr/bin/chromium-browser",
    "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",
  ].filter(Boolean);
  for (const c of candidates) {
    try { if (existsSync(c)) return c; } catch { /* ignore */ }
  }
  throw new Error(
    "找不到 Chrome/Edge。请用 --chrome=<exe路径> 指定,或设置环境变量 CHROME_PATH。\n尝试过:\n  " +
      candidates.join("\n  ")
  );
}

/* ------------------------------------------------------------- CDP 客户端 */

class CDP {
  constructor(wsUrl) {
    this.wsUrl = wsUrl;
    this.ws = null;
    this._id = 0;
    this._pending = new Map();
    this._listeners = [];
  }

  connect() {
    return new Promise((resolve, reject) => {
      const ws = new WebSocket(this.wsUrl);
      this.ws = ws;
      const onErr = (e) => reject(new Error("WebSocket 连接失败: " + (e?.message || e)));
      ws.addEventListener("open", () => { ws.removeEventListener("error", onErr); resolve(); });
      ws.addEventListener("error", onErr);
      ws.addEventListener("message", (ev) => {
        let msg;
        try { msg = JSON.parse(typeof ev.data === "string" ? ev.data : Buffer.from(ev.data).toString("utf8")); }
        catch { return; }
        if (msg.id !== undefined && this._pending.has(msg.id)) {
          const p = this._pending.get(msg.id);
          this._pending.delete(msg.id);
          if (msg.error) p.reject(new Error(`${p.method}: ${msg.error.message} (code ${msg.error.code})`));
          else p.resolve(msg.result);
        } else {
          for (const fn of this._listeners) { try { fn(msg); } catch { /* ignore */ } }
        }
      });
      ws.addEventListener("close", () => {
        for (const [, p] of this._pending) p.reject(new Error("WebSocket 已关闭: " + p.method));
        this._pending.clear();
      });
    });
  }

  on(fn) { this._listeners.push(fn); }

  send(method, params = {}, sessionId) {
    const id = ++this._id;
    const payload = { id, method, params };
    if (sessionId) payload.sessionId = sessionId;
    return new Promise((resolve, reject) => {
      this._pending.set(id, { resolve, reject, method });
      try { this.ws.send(JSON.stringify(payload)); }
      catch (e) { this._pending.delete(id); reject(e); }
    });
  }

  close() { try { this.ws && this.ws.close(); } catch { /* ignore */ } }
}

/* --------------------------------------------------------- 日志采集状态 */

const consoleErrors = [];
let PAGE_SESSION = null;

function collectFromEvent(msg) {
  if (msg.sessionId !== PAGE_SESSION) return;
  const p = msg.params || {};
  if (msg.method === "Runtime.exceptionThrown") {
    const d = p.exceptionDetails || {};
    const text = d.exception?.description || d.exception?.value || d.text || "Unknown exception";
    consoleErrors.push({ text: String(text), source: "exception", ts: Date.now() });
  } else if (msg.method === "Runtime.consoleAPICalled") {
    if (p.type !== "error" && p.type !== "assert") return;
    const text = (p.args || []).map((a) => a.value !== undefined ? a.value : (a.description || a.type)).join(" ");
    consoleErrors.push({ text: String(text), source: "console." + p.type, ts: Date.now() });
  } else if (msg.method === "Log.entryAdded") {
    const e = p.entry || {};
    if (e.level !== "error") return;
    consoleErrors.push({ text: String(e.text || ""), source: "log", ts: Date.now() });
  }
}

/* -------------------------------------------------------------- 浏览器启动 */

let CHROME_PROC = null;
let TEMP_DIR = null;
let cdp = null;

async function sleep(ms) { return new Promise((r) => setTimeout(r, ms)); }

async function withTimeout(promise, ms, what) {
  let t;
  const timeout = new Promise((_, rej) => { t = setTimeout(() => rej(new Error(`超时(${ms}ms): ${what}`)), ms); });
  try { return await Promise.race([promise, timeout]); }
  finally { clearTimeout(t); }
}

async function launchBrowser() {
  const chrome = findChrome();
  vlog("chrome:", chrome);

  TEMP_DIR = mkdtempSync(path.join(tmpdir(), "linnaspro-e2e-"));
  const args = [
    "--headless=new",
    "--remote-debugging-port=0",
    `--user-data-dir=${TEMP_DIR}`,
    "--remote-allow-origins=*",
    "--no-first-run",
    "--no-default-browser-check",
    "--disable-extensions",
    "--disable-gpu",
    "--hide-scrollbars",
    "--mute-audio",
    "--autoplay-policy=no-user-gesture-required",
    "--disable-background-networking",
    "--disable-features=Translate,BackForwardCache",
    "--window-size=1200,900",
    "about:blank",
  ];
  CHROME_PROC = spawn(chrome, args, { stdio: "ignore", windowsHide: true });
  CHROME_PROC.on("error", (e) => { vlog("chrome spawn error:", e.message); });

  const portFile = path.join(TEMP_DIR, "DevToolsActivePort");
  const deadline = Date.now() + 15000;
  let port = 0;
  while (Date.now() < deadline) {
    if (existsSync(portFile)) {
      const raw = readFileSync(portFile, "utf8").split(/\r?\n/).filter(Boolean);
      if (raw[0]) { port = parseInt(raw[0], 10); if (port) break; }
    }
    await sleep(120);
  }
  if (!port) throw new Error("Chrome 未能在 15s 内打开调试端口 (DevToolsActivePort 未就绪)");
  vlog("devtools port:", port);

  let wsUrl;
  try {
    const res = await withTimeout(fetch(`http://127.0.0.1:${port}/json/version`), 5000, "GET /json/version");
    const info = await res.json();
    wsUrl = info.webSocketDebuggerUrl;
  } catch (e) {
    const raw = readFileSync(portFile, "utf8").split(/\r?\n/).filter(Boolean);
    if (raw[1]) wsUrl = `ws://127.0.0.1:${port}${raw[1]}`;
  }
  if (!wsUrl) throw new Error("拿不到 webSocketDebuggerUrl");

  cdp = new CDP(wsUrl);
  cdp.on(collectFromEvent);
  await withTimeout(cdp.connect(), 8000, "连接 browser WebSocket");
}

async function openPage() {
  const { targetId } = await cdp.send("Target.createTarget", { url: "about:blank" });
  const { sessionId } = await cdp.send("Target.attachToTarget", { targetId, flatten: true });
  PAGE_SESSION = sessionId;
  const S = (method, params) => cdp.send(method, params, sessionId);
  await S("Page.enable");
  await S("Runtime.enable");
  await S("Log.enable");
  await S("Emulation.setDeviceMetricsOverride", { width: 1200, height: 900, deviceScaleFactor: 1, mobile: false });
  return { targetId, sessionId, S };
}

/* ------------------------------------------------------------- 页面工具 */

let S = null;

async function evaluate(expression) {
  const r = await S("Runtime.evaluate", {
    expression,
    returnByValue: true,
    awaitPromise: true,
    userGesture: true,
  });
  if (r && r.exceptionDetails) {
    const d = r.exceptionDetails;
    const msg = d.exception?.description || d.exception?.value || d.text || "页面执行异常";
    throw new Error("Runtime.evaluate 抛出: " + String(msg).split("\n")[0]);
  }
  return r?.result?.value;
}

async function waitFor(expression, timeout = 8000, interval = 100, label = "") {
  const deadline = Date.now() + timeout;
  let last;
  while (Date.now() < deadline) {
    try {
      last = await evaluate(expression);
      if (last) return last;
    } catch (e) { last = "ERR:" + e.message; }
    await sleep(interval);
  }
  throw new Error(`等待超时(${timeout}ms)${label ? " [" + label + "]" : ""}: ${expression}\n  最后一次值: ${JSON.stringify(last)}`);
}

function assert(cond, expr, actual) {
  if (cond) return;
  const e = new Error(`断言失败: ${expr}`);
  e.expr = expr;
  e.actual = actual;
  throw e;
}

async function navigate(url) {
  vlog("navigate:", url);
  await S("Page.navigate", { url });
  await waitFor(`document.readyState === 'complete'`, 15000, 100, "navigate readyState");
}

/* --------------------------------------------------------------- 场景框架 */

const results = [];

async function scenario(name, fn) {
  const errStart = consoleErrors.length;
  const t0 = Date.now();
  try {
    await fn();
    const ms = Date.now() - t0;
    results.push({ name, ok: true, ms });
    console.log(`PASS  ${name}  (${ms})`);
  } catch (e) {
    const ms = Date.now() - t0;
    results.push({ name, ok: false, ms });
    console.log(`FAIL  ${name}  (${ms})`);
    console.log(`  ✗ ${e.expr ? "断言: " + e.expr : e.message}`);
    if (e.actual !== undefined) console.log(`    实际: ${e.actual}`);
    const errs = consoleErrors.slice(errStart);
    if (errs.length) {
      console.log(`    本场景期间 console error (${errs.length}):`);
      for (const er of errs.slice(0, 12)) {
        const oneLine = er.text.replace(/\r?\n/g, " ").slice(0, 400);
        console.log(`      - [${er.source}] ${oneLine}`);
      }
    }
  }
}

/* ================================================================ 场景 */

// 1) 页面加载:SPA 挂载、路由守卫跳到 #/login、登录卡片渲染
async function scenarioPageLoad() {
  await scenario("页面加载与路由守卫", async () => {
    const t = Date.now();
    await navigate(ARGS.base);
    await waitFor(`!!document.querySelector('#app') && !!document.querySelector('#app').firstElementChild`, 10000, 100, "SPA 挂载");
    // 未登录应被守卫送到 #/login
    const hash = await waitFor(`location.hash.startsWith('#/login') ? location.hash : null`, 8000, 100, "#/login");
    assert(typeof hash === "string" && hash.startsWith("#/login"), `location.hash 以 #/login 开头`, JSON.stringify(hash));
    // 登录表单存在
    const form = await waitFor(
      `(()=>{const inputs=[...document.querySelectorAll('#app input')];return inputs.length>=1 && [...document.querySelectorAll('#app button')].some(b=>/登|进/.test(b.textContent||'')) ? 'ok' : null;})()`,
      6000, 100, "登录表单"
    );
    assert(form === "ok", "登录卡片含输入框与登录按钮", JSON.stringify(form));
    vlog("加载耗时", Date.now() - t, "ms");
  });
}

// 2) 健康信息:标题/连接文案被 /api/health 数据填充(dev 代理或直连服务端均可)
async function scenarioHealth() {
  await scenario("健康信息渲染", async () => {
    // 代理/服务端可达时,登录页底部会出现「已连接」字样;不可达时出现「服务不可达」也算通过(说明 UI 正常降级)
    const txt = await waitFor(
      `(()=>{const p=[...document.querySelectorAll('#app p')];const t=p.map(e=>e.textContent||'').join('|');return /已连接|服务不可达|正在连接/.test(t)?'ok':null;})()`,
      10000, 150, "连接状态文案"
    );
    assert(txt === "ok", "登录页出现连接状态文案(已连接/服务不可达/正在连接)", JSON.stringify(txt));
    // 无未捕获异常
    const bad = consoleErrors.filter((e) => /Uncaught|TypeError/.test(e.text));
    assert(bad.length === 0, `console error 不含 Uncaught/TypeError`, JSON.stringify(bad.map((b) => b.text.slice(0, 200))));
  });
}

// 3) 主题系统:data-theme 属性被设置(六主题之一或默认墨蓝)
async function scenarioTheme() {
  await scenario("主题 token 生效", async () => {
    const theme = await waitFor(
      `(()=>{const t=document.documentElement.dataset.theme;return t&&['blue','green','amber','celadon','cloud','sand'].includes(t)?t:null;})()`,
      6000, 100, "data-theme"
    );
    assert(typeof theme === "string" && theme.length > 0, `documentElement.dataset.theme ∈ 六主题`, JSON.stringify(theme));
    // CSS 变量真实生效
    const ink = await evaluate(`getComputedStyle(document.documentElement).getPropertyValue('--l-ink').trim()`);
    assert(typeof ink === "string" && ink.length > 0, `--l-ink 有值`, JSON.stringify(ink));
  });
}

// 4) 静态资源:全部 script/style 均加载成功(无 404)
async function scenarioAssets() {
  await scenario("静态资源完整", async () => {
    const bad = await evaluate(
      `performance.getEntriesByType('resource').filter(r=>r.responseStatus>=400||r.transferSize===0&&r.decodedBodySize===0&&r.duration>0).length`
    );
    assert(typeof bad === "number" && bad === 0, `无加载失败的静态资源`, JSON.stringify(bad));
  });
}

/* ================================================================ 主流程 */

async function main() {
  const t0 = Date.now();
  console.log(`LinNasPro smoke(Vue 3 新 UI)— base: ${ARGS.base}`);
  await launchBrowser();
  const page = await openPage();
  S = page.S;

  try { await S("Page.enable"); } catch { /* already */ }

  try {
    await scenarioPageLoad();
    await scenarioHealth();
    await scenarioTheme();
    await scenarioAssets();
  } finally {
    const passed = results.filter((r) => r.ok).length;
    const failed = results.length - passed;
    const total = ((Date.now() - t0) / 1000).toFixed(1);
    console.log("");
    console.log(`${passed} passed / ${failed} failed  total ${total}s`);
    if (failed > 0) process.exitCode = 1;

    if (ARGS.keepOpen) {
      console.log(`\n[keep-open] 浏览器与临时目录保留:`);
      console.log(`  user-data-dir: ${TEMP_DIR}`);
    } else {
      await cleanup();
    }
  }
}

async function cleanup() {
  try { if (cdp) await withTimeout(cdp.send("Browser.close"), 3000, "Browser.close").catch(() => {}); } catch { /* ignore */ }
  try { cdp && cdp.close(); } catch { /* ignore */ }
  try { if (CHROME_PROC && !CHROME_PROC.killed) CHROME_PROC.kill(); } catch { /* ignore */ }
  await sleep(400);
  if (TEMP_DIR) {
    for (let i = 0; i < 4; i++) {
      try { rmSync(TEMP_DIR, { recursive: true, force: true, maxRetries: 3, retryDelay: 150 }); break; }
      catch { await sleep(300); }
    }
  }
}

process.on("SIGINT", async () => { await cleanup(); process.exit(130); });

main().catch(async (e) => {
  console.error("致命错误:", e && e.stack ? e.stack : e);
  try { await cleanup(); } catch { /* ignore */ }
  process.exitCode = 1;
  if (results.length) {
    const passed = results.filter((r) => r.ok).length;
    console.log(`\n${passed} passed / ${results.length - passed} failed`);
  }
});
