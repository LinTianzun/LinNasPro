# 对话空间:会话 / 群聊 / 附件签名 / 限流（第四批设计）

> 目标：把「同一账号跨设备收件箱」扩展为「账号之间的会话」，并补齐 P2 与新增交互。
> 兼容：旧消息一律归入各账号的默认会话 `self:<accountKey>`（UI 显示「我的设备」），历史不丢。

## 数据模型（space.db）

```sql
CREATE TABLE IF NOT EXISTS space_conversations (
  id TEXT PRIMARY KEY,            -- self:<owner> / direct:<a>|<b> / group:<random> / device:<devKey>|<devKey>...
  kind TEXT NOT NULL,             -- self | direct | group | device
  title TEXT NOT NULL DEFAULT '',
  owner TEXT NOT NULL,            -- 创建者 accountKey
  created INTEGER NOT NULL,
  updated INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS space_members (
  conv_id TEXT NOT NULL,
  member TEXT NOT NULL,           -- 账号成员: accountKey（如 id:u1）; 设备成员: dev:<accountKey>:<deviceID>
  role TEXT NOT NULL DEFAULT 'member', -- owner | member
  added INTEGER NOT NULL,
  PRIMARY KEY (conv_id, member)
);
-- 迁移：ALTER TABLE space_messages ADD COLUMN conv_id TEXT NOT NULL DEFAULT '';
-- 空 conv_id 视为该消息所属账号的 self:<accountKey>；列表时统一按账号解析。
CREATE TABLE IF NOT EXISTS space_downloads (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  attachment TEXT NOT NULL, account TEXT NOT NULL,
  ip TEXT NOT NULL DEFAULT '', ua TEXT NOT NULL DEFAULT '', at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS space_meta (k TEXT PRIMARY KEY, v TEXT NOT NULL); -- 存附件签名密钥
```

## HTTP 契约（所有接口 accessUser）

- `GET /api/space/conversations` → `{items:[{id,kind,title,members:[{key,name,isMe}],last:{seq,text,kind,created,sender}|null,unread,updated}]}`
  - 必须含当前账号的 self 会话（不存在时隐式返回，不落库也可）。
  - 排序：updated 降序。
- `POST /api/space/conversations` `{kind:"direct"|"group"|"device", members:[...], title?:string}`
  - members 不含自己（服务端自动加入自己）。
  - direct：两人唯一，重复创建返回既有会话（幂等）。
  - group：至少 2 个其他成员；`owner=自己`。
  - 成员必须是真实存在的账号（多用户时校验 users.json；单机模式只有自己 → direct/group 返回 400）。
  - **device（同账号「设备↔设备」会话）**：`members` 是设备成员键 `dev:<accountKey>:<deviceID>`，且必须都在发起者账号下；发起请求所用的设备（`X-Device-Id`）自动成为成员。至少 2 台设备，否则 400。会话 id 形如 `device:<devKey>|<devKey>...`（幂等）。
    - 设备成员键解析：`dev:` 前缀后用 `LastIndex(":")` 右拆出 accountKey 与 deviceID（账号 key 形如 `id:u1` 含冒号，deviceID 视为单段不含冒号）。
    - 设备注册表 `devices.json` 无账号归属，因此「设备是否存在于该账号」以 `space_messages` 中 `owner+device_id` 是否出现过（`peerDevices`）为准；从未使用过对话空间的设备返回 400「该设备尚未在使用对话空间」。
  - **成员可见性**：账号成员对同账号所有设备可见；设备成员只对对应设备可见。设备会话（kind=device）里，消息列表 / 搜索 / 已读 / 删除一律按 `device_id` 过滤，只返回成员设备的消息（发件人自己设备的消息当然可见），非成员设备与其他账号一律 403。
- `POST /api/space/conversations/update` `{id,title?,addMembers?:[],removeMembers?:[]}` 仅 owner。
- `POST /api/space/conversations/leave` `{id}`：成员退出（self 不可退；owner 退出即删除群并通知成员无会话）。
- `DELETE /api/space/conversations?id=` 仅 owner（self 返回 400）。
- `GET /api/space/peers` → `{accounts:[{key,name,self:boolean,devices:[{id,name,platform,lastSeen}]}]}`
  - 来源：users.json + space_messages 里出现过的 deviceId/deviceName（同账号聚合）；用于「选择几台设备组成群聊」的候选列表。
  - `self:true` 的当前账号条目同样列出自己的设备（含 id/name/platform/lastSeen），供「同账号设备建群」选择。
- `GET /api/space/messages?conv=<id>&after=&before=&limit=`：非成员一律 403；`conv` 省略等价 self。
- `POST /api/space/messages` `{conv?, text?, attachments?, replyTo?, clientId?, deviceId?, deviceName?, platform?}`：非成员 403；self 可省略 conv。
- `POST /api/space/read` `{conv?, seq}`：只更新自己在该会话的游标。
- `POST /api/space/messages/forward` `{fromConv, seqs:[int64], toConv}` → `{messages:[spaceMessage]}`
  - `fromConv` / `toConv` 必须都是当前设备可访问的会话（`toConv` 省略或空串等价 self）。
  - 只能转发自己 owner 的消息（owner 不匹配 403）。
  - 每条在 `toConv` 新建一条：`body` 原样、`sender=当前账号`、`device=当前设备`、`reply_*` 置空；附件逐个复制为新行 + 新文件路径，按真实字节计入 owner 配额（`vpath` 链接不复制、不占配额）；失败清理已复制的文件与行（事务 + 补偿）。
  - 成功向 `toConv` 成员推送 SSE `message` 事件。
- `POST /api/space/messages/delete` 兼容两种请求：
  - 旧：`{seq:N}` — 按账号归属删除单条，返回 `{ok:true}`。
  - 批量：`{seqs:[int64], conv}`（`conv` 可为空串=self）— 逐条校验 owner + 会话成员（设备会话再校验 device），返回 `{ok:true, deleted:[seq,...]}`；附件文件随消息删除。
- `POST /api/space/attachments/zip` `{conv, seqs:[int64]}` → 直接流式返回 `application/zip`
  - `Content-Disposition: attachment; filename="space-<conv>-<ts>.zip"`（conv 为空时用 `self`）。
  - 按 `seqs` 顺序收集该会话（本人）消息里的附件，条目名用附件原名，重名依次加 ` (1)`/` (2)` 去重；只打包本人、本会话消息的附件。
  - 校验会话成员；无附件返回 404 文本；用 `zip.Writer` 直写 `ResponseWriter`（边写边 flush），不落盘到数据目录。
- 错误码约定（对话空间通用）：`400` 请求/参数/成员非法（如设备会话不足 2 台、设备不存在、消息不属于该会话）；`403` 非成员 / 非本人消息 / 无权访问；`404` 消息或附件不存在；`503` 对话空间不可用；`429` 发送限流（带 `retryAfter`）。
- `GET /api/space/status` 增加 `unreadByConv: {convId: n}`（老的 `unread` 保留=各会话之和）。
- 附件下载签名：
  - 列表/发送返回的 `attachment.url` 形如 `/api/space/attachment?id=<id>&exp=<unix>&sig=<hex>`，TTL 30 分钟（每次列表重新签发）。
  - `GET /api/space/attachment` 校验 id/exp/sig（HMAC-SHA256，密钥存 `space_meta`，首次随机生成），过期/签名错返回 403；成功后写 `space_downloads` 审计（account=下载者）。
  - `GET /api/space/downloads?limit=`：管理员可见全部、普通用户只看自己。
- 发送限流：每账号滑动窗口 60 秒内最多 60 条（可常量），超限 429 + `{"error":"发送过于频繁","retryAfter":秒}`。

## UI 要点（Web / Android 同契约）
- 会话列表侧栏：我的设备 / 单聊 / 群聊；未读角标；新建会话（选账号→自动带出其设备）。
- 群聊创建：多选设备行（按账号分组），标题可选。
- 批量下载：消息多选 → 逐个下载（Web 打包 zip 可选；Android 顺序下载到下载目录）。
- 复制图片：优先把图片字节写入剪贴板（Web `navigator.clipboard.write([new ClipboardItem({'image/png': blob})])`，失败回落到复制链接并提示；Android `ClipboardManager` + `FileProvider` content URI，失败回落）。
