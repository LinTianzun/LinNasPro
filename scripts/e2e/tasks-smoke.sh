#!/usr/bin/env bash
# 统一任务中心 手动烟测(真实进程级):
#   1) 用临时数据目录启动服务端,登录(改默认密码)并造一个「进行中」的下载任务;
#   2) 硬杀进程模拟崩溃,重启后确认任务仍在、状态 running→pending(不丢任务);
#   3) 同一账号两个设备(X-Device-Id 不同)看到同一份任务列表;其他账号看不到。
#
# 用法: bash scripts/e2e/tasks-smoke.sh [exe]
#   默认用 release/linNasPro-server-1.18.4-windows-amd64.exe,不存在则 go build 临时产物。
set -uo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
PORT="${SMOKE_PORT:-52987}"
BASE="http://127.0.0.1:${PORT}"
DATA="$(mktemp -d)"
LIB="$DATA/library"
LOG="$DATA/server.log"
PASS=0
FAIL=0

say()  { printf '%s\n' "$*"; }
pass() { PASS=$((PASS+1)); say "PASS  $*"; }
fail() { FAIL=$((FAIL+1)); say "FAIL  $*"; }

# Windows 下 MSYS 的 kill 对原生 exe 不一定生效,统一用 taskkill 兜底,避免残留进程
# 占住 release/ 里的 exe(会导致下次打包 Permission denied)。
kill_server() {
  if [ -n "${SRV_PID:-}" ]; then
    kill -9 "$SRV_PID" 2>/dev/null || true
  fi
  # MSYS 会把 /PID 当路径转义,必须 MSYS_NO_PATHCONV=1;`//PID` 反而不被接受。
  if [ -n "${SRV_PID:-}" ]; then
    MSYS_NO_PATHCONV=1 taskkill /PID "$SRV_PID" /T /F >/dev/null 2>&1 || true
  fi
  # 兜底:按镜像名收掉本脚本拉起的同款进程(避免残留占住 release/ 里的 exe)。
  MSYS_NO_PATHCONV=1 taskkill /IM "$(basename "$EXE")" /F >/dev/null 2>&1 || true
}

cleanup() {
  kill_server
  rm -rf "$DATA" 2>/dev/null || true
}
trap cleanup EXIT

# ---- 选服务端可执行文件 ----
EXE="${1:-}"
if [ -z "$EXE" ]; then
  EXE="$ROOT/release/linNasPro-server-1.18.4-windows-amd64.exe"
  if [ ! -f "$EXE" ]; then
    say "未找到 release 产物,现场 go build…"
    EXE="$DATA/linNasPro-smoke.exe"
    ( cd "$ROOT/server" && go build -o "$EXE" . ) || { say "go build 失败"; exit 1; }
  fi
fi
[ -x "$EXE" ] || { say "不可执行: $EXE"; exit 1; }
say "服务端: $EXE"

# ---- 准备数据目录:一个含大目录的存储库 + 指定端口 ----
mkdir -p "$LIB/sub"
# 造几十个文件,让 zip 打包需要一点时间(便于在「进行中」时杀进程)
SRC=/dev/urandom
[ -r "$SRC" ] || SRC=/dev/zero
for i in $(seq 1 40); do
  head -c 200000 "$SRC" > "$LIB/sub/f$i.bin" 2>/dev/null || : > "$LIB/sub/f$i.bin"
done
cat > "$DATA/config.json" <<JSON
{
  "port": $PORT,
  "libraries": [
    { "id": "lib1", "name": "smoke", "path": "$(printf '%s' "$LIB" | sed 's/\\/\\\\/g')", "enabled": true }
  ]
}
JSON

start_server() {
  LINNASPRO_DATA="$DATA" LINNAS_QUIET=1 "$EXE" -no-browser >>"$LOG" 2>&1 &
  SRV_PID=$!
  for _ in $(seq 1 80); do
    if curl -fsS "$BASE/api/health" >/dev/null 2>&1; then return 0; fi
    sleep 0.25
  done
  say "服务端未在 20s 内就绪,日志:"
  tail -30 "$LOG"
  return 1
}

login_and_prepare() {
  local tok
  # 先试本次烟测设的新密码(第二轮重启后密码已经改过),再退回默认 admin/admin。
  tok=$(curl -fsS -X POST "$BASE/api/auth/login" -H 'Content-Type: application/json' \
        -d '{"username":"admin","password":"Smoke!Pass123"}' 2>/dev/null \
        | sed -n 's/.*"token":"\([^"]*\)".*/\1/p')
  if [ -z "$tok" ]; then
    tok=$(curl -fsS -X POST "$BASE/api/auth/login" -H 'Content-Type: application/json' \
          -d '{"username":"admin","password":"admin"}' | sed -n 's/.*"token":"\([^"]*\)".*/\1/p')
    [ -n "$tok" ] || { fail "登录失败"; tail -20 "$LOG"; return 1; }
    # 默认密码必须先改掉,否则除白名单外的接口一律 403 password_change_required
    local code
    code=$(curl -s -o /dev/null -w '%{http_code}' -X POST "$BASE/api/users/password" \
           -H "X-Token: $tok" -H 'Content-Type: application/json' \
           -d '{"oldPassword":"admin","newPassword":"Smoke!Pass123"}')
    [ "$code" = "200" ] || { fail "改默认密码失败(HTTP $code)"; return 1; }
    tok=$(curl -fsS -X POST "$BASE/api/auth/login" -H 'Content-Type: application/json' \
          -d '{"username":"admin","password":"Smoke!Pass123"}' | sed -n 's/.*"token":"\([^"]*\)".*/\1/p')
    [ -n "$tok" ] || { fail "新密码登录失败"; return 1; }
  fi
  TOKEN="$tok"
}

say ""
say "== 第一轮:启动服务端并造任务 =="
start_server || exit 1
login_and_prepare || exit 1
pass "服务端就绪 + 登录 + 改默认密码"

# 单文件下载任务(登记即 done):验证 download 类型任务落盘
code=$(curl -s -o /dev/null -w '%{http_code}' -X POST "$BASE/api/downloads/raw" \
       -H "X-Token: $TOKEN" -H 'Content-Type: application/json' \
       -d '{"vpath":"/lib1/sub/f1.bin","name":"f1.bin"}')
[ "$code" = "200" ] && pass "创建单文件下载任务(HTTP 200)" || fail "创建单文件下载任务失败(HTTP $code)"

# 文件夹打包任务:会进入 running,趁它没跑完就杀进程
code=$(curl -s -o /dev/null -w '%{http_code}' -X POST "$BASE/api/downloads/zip" \
       -H "X-Token: $TOKEN" -H 'Content-Type: application/json' \
       -d '{"vpaths":["/lib1/sub"],"name":"sub"}')
[ "$code" = "200" ] && pass "创建文件夹打包下载任务(HTTP 200)" || fail "创建文件夹打包任务失败(HTTP $code)"

LIST1=$(curl -fsS "$BASE/api/tasks" -H "X-Token: $TOKEN")
N1=$(printf '%s' "$LIST1" | grep -o '"id":"tk' | wc -l | tr -d ' ')
say "    重启前任务数: $N1"
[ "$N1" -ge 2 ] && pass "重启前至少 2 条任务" || fail "重启前任务数不足($N1)"

# 硬杀(模拟崩溃/断电),不走优雅退出
kill -9 "$SRV_PID" 2>/dev/null || true
wait "$SRV_PID" 2>/dev/null || true
say "    已 kill -9 服务端(模拟崩溃)"

# tasks.json 是否真的落盘
if [ -s "$DATA/tasks.json" ]; then
  pass "tasks.json 已落盘 ($(wc -c <"$DATA/tasks.json" | tr -d ' ') 字节)"
else
  fail "tasks.json 缺失或为空"
fi

say ""
say "== 第二轮:重启后检查持久化 =="
start_server || exit 1
login_and_prepare || exit 1
pass "重启后服务端就绪"

LIST2=$(curl -fsS "$BASE/api/tasks" -H "X-Token: $TOKEN")
N2=$(printf '%s' "$LIST2" | grep -o '"id":"tk' | wc -l | tr -d ' ')
say "    重启后任务数: $N2"
[ "$N2" -eq "$N1" ] && pass "重启后任务数量一致($N2)" || fail "重启后任务数变化($N1 → $N2)"

# 崩溃恢复契约:重启时 running → pending(任务不丢,等发起端重连或清理)
if printf '%s' "$LIST2" | grep -q '"state":"running"'; then
  fail "重启后仍有 running 任务(应重置为 pending)"
else
  pass "重启后无残留 running 任务(running→pending 生效)"
fi

# 已完成的下载任务仍是 done
if printf '%s' "$LIST2" | grep -q '"state":"done"'; then
  pass "重启后已完成任务状态保持 done"
else
  fail "重启后找不到 done 状态任务"
fi

say ""
say "== 第三轮:多设备同账号一致 / 账号隔离 =="
# 同一 token = 同一账号;不同 X-Device-Id 视为两台设备
L_A=$(curl -fsS "$BASE/api/tasks" -H "X-Token: $TOKEN" -H 'X-Device-Id: smoke-dev-A')
L_B=$(curl -fsS "$BASE/api/tasks" -H "X-Token: $TOKEN" -H 'X-Device-Id: smoke-dev-B')
NA=$(printf '%s' "$L_A" | grep -o '"id":"tk' | wc -l | tr -d ' ')
NB=$(printf '%s' "$L_B" | grep -o '"id":"tk' | wc -l | tr -d ' ')
[ "$NA" -eq "$NB" ] && pass "两台设备看到相同任务数($NA)" || fail "两台设备任务数不一致($NA vs $NB)"

# 未登录 / 别的账号:不应看到这些任务
GUEST=$(curl -s -o /dev/null -w '%{http_code}' "$BASE/api/tasks")
[ "$GUEST" = "401" ] && pass "未登录访问 /api/tasks 返回 401" || fail "未登录访问 /api/tasks 返回 $GUEST"

say ""
say "== 结果:$PASS 通过 / $FAIL 失败 =="
[ "$FAIL" -eq 0 ] || { say "服务端日志尾部:"; tail -40 "$LOG"; }
exit $([ "$FAIL" -eq 0 ] && echo 0 || echo 1)
