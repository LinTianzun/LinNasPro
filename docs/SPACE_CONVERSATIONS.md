# 对话空间:会话 / 群聊 / 附件签名 / 限流（第四批设计）

> 目标：把「同一账号跨设备收件箱」扩展为「账号之间的会话」，并补齐 P2 与新增交互。
> 兼容：旧消息一律归入各账号的默认会话 `self:<accountKey>`（UI 显示「我的设备」），历史不丢。

## 数据模型（space.db）

```sql
CREATE TABLE IF NOT EXISTS space_conversations (
  id TEXT PRIMARY KEY,            -- self:<owner> / direct:<a>|<b> / group:<random>
  kind TEXT NOT NULL,             -- self | direct | group
  title TEXT NOT NULL DEFAULT '',
  owner TEXT NOT NULL,            -- 创建者 accountKey
  created INTEGER NOT NULL,
  updated INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS space_members (
  conv_id TEXT NOT NULL,
  member TEXT NOT NULL,           -- accountKey（= playbackUserKey）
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
- `POST /api/space/conversations` `{kind:"direct"|"group", members:["accountKey",...], title?:string}`
  - members 不含自己（服务端自动加入自己）。
  - direct：两人唯一，重复创建返回既有会话（幂等）。
  - group：至少 2 个其他成员；`owner=自己`。
  - 成员必须是真实存在的账号（多用户时校验 users.json；单机模式只有自己 → direct/group 返回 400）。
- `POST /api/space/conversations/update` `{id,title?,addMembers?:[],removeMembers?:[]}` 仅 owner。
- `POST /api/space/conversations/leave` `{id}`：成员退出（self 不可退；owner 退出即删除群并通知成员无会话）。
- `DELETE /api/space/conversations?id=` 仅 owner（self 返回 400）。
- `GET /api/space/peers` → `{accounts:[{key,name,self:boolean,devices:[{id,name,platform,lastSeen}]}]}`
  - 来源：users.json + space_messages 里出现过的 deviceId/deviceName（同账号聚合）；用于「选择几台设备组成群聊」的候选列表。
- `GET /api/space/messages?conv=<id>&after=&before=&limit=`：非成员一律 403；`conv` 省略等价 self。
- `POST /api/space/messages` `{conv?, text?, attachments?, replyTo?, clientId?, deviceId?, deviceName?, platform?}`：非成员 403；self 可省略 conv。
- `POST /api/space/read` `{conv?, seq}`：只更新自己在该会话的游标。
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
