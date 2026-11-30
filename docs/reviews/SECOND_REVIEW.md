# LinNasPro 第二轮深入代码审查报告

> **审查方式：** 只读静态代码审查\
> **审查分支：** `main`\
> **审查仓库：**
> [LinTianzun/LinNasPro](https://github.com/LinTianzun/LinNasPro)\
> **审查范围：** Go 服务端、Android 客户端、Web
> 管理端、三端联动、产品规划\
> **重要说明：**
> 本轮未修改仓库、未提交代码。以下结论来自源码静态检查；尚未执行完整运行时验证或漏洞利用验证。

------------------------------------------------------------------------

## 一、审查范围与结论摘要

本轮检查了仓库文件树、服务端路由与鉴权、文件操作和上传、SQLite
索引、对话空间、保险箱、Android 网络与传输、Web API
与状态管理等关键代码。

**审查边界：**
已检查路由声明和主要安全边界，并对关键业务链路进行了源码级分析；但尚未将所有接口的每个
handler、所有 Activity 和所有 Vue
页面逐行审完，也没有在本地运行完整测试矩阵。因此，下文区分源码可确认的问题、需要进一步验证的风险，以及架构改进建议，不将推测表述为已复现故障。

### 当前版本快照

  组件            版本
  ----------- --------
  Go 服务端     1.15.3
  Android       1.8.37
  Web            1.8.2

### 核心结论

  ------------------------------------------------------------------------------------------------------------------------
  优先级                  关注领域                   主要发现
  ----------------------- -------------------------- ---------------------------------------------------------------------
  P1                      服务器文件系统访问边界     普通用户可调用绝对路径目录浏览接口；普通文件 API 未统一处理符号链接和
                                                     Windows junction 的真实路径

  P1                      首次启动管理员保护         服务端创建
                                                     `admin/admin`，但鉴权中间件没有强制限制尚未修改初始密码的管理员会话

  P2                      跨设备消息同步与任务传输   对话空间 SSE 订阅存在潜在事件丢失窗口；Android
                                                     上传/下载队列存在结束阶段入队竞态

  P2                      三端 API 契约              Go、Android、Web 分别维护接口和数据结构，缺少统一 API 契约来源

  P2                      客户端架构                 Android 已建立 Repository、ViewModel 和部分 Controller，但旧 Activity
                                                     与大型 API Client 仍承担较多业务
  ------------------------------------------------------------------------------------------------------------------------

建议先解决 P1，再处理跨设备可靠性和客户端架构问题。暂时不建议马上启动 AI
知识库、影视海报墙等大型新功能。

------------------------------------------------------------------------

## 二、Go 服务端审查

### 2.1 接口与权限审查

**主要文件：**

-   [`server/routes.go`](https://github.com/LinTianzun/LinNasPro/blob/main/server/routes.go)
-   [`server/api.go`](https://github.com/LinTianzun/LinNasPro/blob/main/server/api.go)
-   [`server/security.go`](https://github.com/LinTianzun/LinNasPro/blob/main/server/security.go)
-   [`server/route_test.go`](https://github.com/LinTianzun/LinNasPro/blob/main/server/route_test.go)

#### 已有设计值得保留

当前服务端已经具备相对清晰的权限模型：

  角色     权限
  -------- --------------------------------------
  admin    全部权限
  user     普通文件读写，不能修改系统设置和用户
  viewer   只读，少数个人状态操作例外

值得保留的设计：

1.  `withToken` 统一负责身份验证和权限判断。
2.  未知 API 对非管理员默认拒绝，避免新增接口时意外放行。
3.  `sessions.json` 保存 TokenHash，而不是直接保存会话令牌。
4.  登录失败次数和锁定状态会持久化，避免通过重启服务绕过登录防爆破。
5.  路由声明和非管理员访问白名单有测试交叉检查。
6.  `TestAPIRoutesAccessMatchesAuthorizeLists`
    能发现路由声明与权限名单不一致的问题。

#### 问题 1：普通用户可以浏览服务器任意绝对路径目录

> **状态（2026-11-30）：已修复。** 路由改为 `accessAdmin`，并从 `nonAdminReadPaths` 移除；`authorize_test.go` 增加 admin/user/viewer 三角色矩阵与 HTTP 层 401/403/200 用例。接口路径与响应结构未变。

**风险等级：P1（高）**

**涉及位置：**

-   `server/routes.go` 第 121 行
-   `server/fsops.go` 第 49---78 行
-   `server/api.go` 中的 `authorize`

路由声明：

``` go
{http.MethodGet, "/api/fs/dirs", accessUser, (*Server).handleFsDirs},
```

该接口允许已登录用户访问。`handleFsDirs` 接收服务器本机绝对路径：

``` go
p := strings.TrimSpace(r.URL.Query().Get("path"))
abs, err := filepath.Abs(p)
ents, err := os.ReadDir(abs)
```

它没有要求请求路径必须属于已注册存储库，也没有要求调用者必须是管理员。

**影响：** 普通用户或 viewer
可以尝试查询服务器其他目录的子目录名称，例如服务端应用目录、数据目录、用户配置目录或其他磁盘目录。当前主要暴露目录结构，并不等同于直接读取文件内容，但已超出普通用户应有的访问范围。

**改进方案：**

-   将 `/api/fs/dirs` 改为管理员专用。
-   普通用户需要目录浏览时，只允许通过 `/api/ls` 浏览已授权的存储库。
-   对管理员接口增加专门的权限测试。

**验收标准：**

-   user 和 viewer 调用 `/api/fs/dirs` 均返回 403。
-   admin 正常使用目录选择器。
-   路由权限测试覆盖该接口。

#### 问题 2：普通文件 API 没有统一处理符号链接和 junction

> **状态（2026-11-30）：已修复。** `Config.Resolve` 在词法边界之后统一做真实路径复核（`server/realpath_windows.go` 通过句柄 `GetFinalPathNameByHandle` 解析 symlink/junction，避免 `EvalSymlinks` 在 Windows 上不解析 junction 的问题）；所有走 `Resolve` 的文件 API（ls/raw/stream/thumb/zip/upload/move/copy/delete/rename 等）统一生效，返回的仍是词法路径。库内链接放行、指向库外的链接拒绝；库根不存在时保持原有「不存在」语义。新增 `store_realpath_test.go` 覆盖缺失尾部、库外链接与库内链接。

**风险等级：P1（高）**

**涉及文件：**

-   `server/store.go` 第 23---48 行
-   `server/api.go` 第 640---674 行
-   `server/fsops.go`
-   `server/webdav.go` 第 162---211 行

目前 `Config.Resolve()` 主要通过 `filepath.Clean` 和 `withinRoot`
做词法路径检查：

``` go
abs = filepath.Join(lib.Path, filepath.FromSlash(rel))

if !withinRoot(lib.Path, abs) {
    return nil, "", errBadPath
}
```

这种方式可以阻止普通 `../`
路径穿越，但无法保证最终访问的真实文件仍然位于存储库内。

例如存储库中存在指向外部目录的符号链接或 junction：

``` text
H:\NAS\
    movies\
    documents\
    external -> D:\Private\
```

如果存储库内存在指向外部目录的链接，普通文件 API
可能通过它访问存储库外部的文件。

`server/webdav.go` 的 `resolve()` 已经使用 `filepath.EvalSymlinks(...)`
并通过真实路径再次验证根目录边界，但普通
`/api/raw`、`/api/stream`、移动、复制等操作没有统一复用同一套真实路径检查。

**改进方案：**

建立统一的文件系统访问流程：

``` text
ResolveVirtualPath
    ↓
词法路径验证
    ↓
真实路径解析
    ↓
符号链接 / junction 检查
    ↓
存储库根目录验证
    ↓
保险箱 / 回收站 / 排除目录检查
    ↓
执行文件操作
```

需要特别处理 Windows reparse point 和路径检查后的竞态问题。不能只在
`Resolve()` 中简单增加一次 `EvalSymlinks()` 就认为彻底解决。

**验收标准：**

-   存储库内指向外部目录的链接不能读取外部文件。
-   不能通过链接删除或覆盖外部文件。
-   移动、复制、ZIP、缩略图、在线播放也使用一致的边界规则。
-   WebDAV 和普通 API 的安全行为一致。

#### 问题 3：默认管理员密码没有服务端强制修改保护

> **处理结果（2026-12-01，已修复）**：`withToken` 在鉴权后检查 `MustChangePassword`：为 true 时只放行
> `/api/auth/me`、`/api/auth/logout`、`/api/users/password`，其余接口返回
> `403 {"error":"请先修改默认密码","code":"password_change_required"}`。该标记目前只由
> `EnsureDefaultAdmin`（admin/admin）设置，改密成功即清除；普通账号、全局口令模式与已改密账号
> 完全不受影响，不会动用户密码或其它账号标记。Web 设置向导页也会先弹改密弹层；Android 1.8.44
> （versionCode 53）在登录、会话校验或收到该 403 时弹强制改密弹层，改密后自动继续。
> 注意：1.8.43 及更早的 Android 在默认 admin 未改密时会被拦截且没有改密入口，需升级到 1.8.44。

**风险等级：P1（高）**

**涉及文件：**

-   `server/security.go` 第 396---417 行
-   `server/api.go` 第 240---264 行
-   `server/setup.go`

首次启动时：

``` go
salt, hash := hashPassword("admin")
```

会创建：

``` text
用户名：admin
密码：admin
角色：admin
MustChangePassword：true
```

Web 端会根据 `mustChangePassword` 提醒用户修改密码。但
`MustChangePassword` 目前主要是账号状态和前端提醒。检查 `withToken()` 与
`authorize()` 后，没有发现服务端针对这个状态的统一拦截。

这意味着用户即使没有完成修改密码，仍然可能直接调用其他管理员
API。如果服务部署后立即开放给不可信网络，而管理员尚未完成初始化，会形成危险的默认凭据暴露窗口。

**改进方案：**

在服务端认证之后增加初始化状态限制：

``` text
登录成功
    ↓
检查 MustChangePassword
    ↓
如果为 true
    ├── 允许：修改自己的密码、退出、查询必要初始化状态
    └── 拒绝：文件操作、用户管理、系统设置、备份等其他接口
```

同时建议：

-   首次启动使用一次性随机初始密码，或者要求用户通过本机初始化流程设置密码。
-   最低密码长度从 4 位提高。
-   管理员密码修改后撤销旧会话，或至少重新验证当前会话。
-   初始化向导未完成时，Web 页面和服务端保持一致的限制。

**验收标准：** 即使直接用 HTTP 客户端调用
API，也无法绕过初始密码修改要求。

------------------------------------------------------------------------

### 2.2 上传与文件操作

**主要文件：**

-   [`server/upload.go`](https://github.com/LinTianzun/LinNasPro/blob/main/server/upload.go)
-   [`server/fsops.go`](https://github.com/LinTianzun/LinNasPro/blob/main/server/fsops.go)
-   [`server/api.go`](https://github.com/LinTianzun/LinNasPro/blob/main/server/api.go)

#### 已有实现

当前分块上传具备：

-   上传会话 ID
-   分块偏移校验
-   文件大小限制
-   `.part` 临时文件
-   暂停后续传
-   完成后重命名
-   取消和空闲会话清理

#### 问题 4：上传会话没有绑定创建者身份

**风险等级：P2（中高）**

> **状态（2026-11-30）：已修复。** 上传会话新增不可变的 `OwnerKey`（`playbackUserKey`：用户 ID / 用户名 / 开放模式 guest），`status`、`chunk`、`complete`、`abort` 在读写前校验归属，非创建者一律按 `404 上传会话不存在` 处理（不泄露会话是否存在）。对话空间附件会话同样绑定归属键。`upload_test.go` 增加双账号越权与创建者续传用例。

**涉及文件：** `server/upload.go`

当前上传会话保存：

``` go
type uploadSession struct {
    ID       string
    LibID    string
    DestAbs  string
    Size     int64
    Received int64
}
```

普通文件上传会话没有记录创建者 UserID。后续
`/api/upload/status`、`/api/upload/chunk`、`/api/upload/complete`、`/api/upload/abort`
都主要依靠上传 ID 定位会话。

上传 ID 是随机生成的 128
位标识，因此不能简单地说别人可以轻易猜到。但它实际上承担 bearer
capability 的角色：知道 ID 的调用者就可以操作对应会话。

**改进方案：**

上传会话增加：

``` go
OwnerUserID string
CreatedBy   string
```

每次 status、chunk、complete、abort 都校验当前用户。

同时明确重启后 `.part`
文件的恢复规则，避免不同用户意外接管其他用户未完成的上传。

#### 问题 5：文件移动和复制需要加强失败回滚

> **状态（2026-11-30）：已修复。** 跨盘移动/复制改为「复制到同目录隐藏临时目标（`.linnas-tmp-*`）→ 校验文件数/目录数/总字节 → 原子改名为正式目标」；失败自动清理临时目标，不覆盖已有目标。源删除失败会明确返回「已复制到目标，但源文件删除失败」并保留两边索引。`copyTree` 拒绝符号链接与 junction（含 reparse point 属性检查），回收站跨盘移动/恢复同样复用该逻辑。新增 `fsops_copy_test.go` 覆盖链接拒绝、失败清理、正常复制与接口级行为。

**风险等级：P2（中高）**

**涉及文件：** `server/fsops.go`

目前跨盘移动采用：

``` text
先 Rename
    ↓
Rename 失败
    ↓
CopyTree
    ↓
RemoveAll 源目录
```

代码中有类似逻辑：

``` go
if cerr := copyTree(src, dst); cerr != nil {
    ...
}
_ = os.RemoveAll(src)
```

源目录删除错误被忽略。这可能造成复制成功、删除失败，最终出现两个文件副本；如果复制过程中失败，也需要检查是否留下部分目标文件。

**改进方案：**

1.  目标目录创建临时目标。
2.  复制完成并校验文件数量、大小或哈希。
3.  原子地将临时目标改为正式目标。
4.  删除源文件。
5.  删除失败时返回明确的"复制成功但源文件未删除"状态。
6.  将部分失败的临时目标纳入清理任务。
7.  `copyTree()` 明确处理符号链接，不应无条件通过 `os.Stat()` 跟随链接。

------------------------------------------------------------------------

### 2.3 数据库与并发

**主要文件：**

-   [`server/index.go`](https://github.com/LinTianzun/LinNasPro/blob/main/server/index.go)
-   [`server/space.go`](https://github.com/LinTianzun/LinNasPro/blob/main/server/space.go)

#### 已有实现值得保留

索引数据库使用：

-   SQLite WAL
-   `busy_timeout(5000)`
-   `synchronous(NORMAL)`
-   多连接池
-   文件、内容、签名和存储快照分表
-   FTS5 全文索引

对话空间也有独立的
`space.db`，并按账号进行消息隔离，附件与消息元数据分开保存。

#### 问题 6：全量索引扫描长时间持有写事务

> **处理结果（2026-11-30，已修复）**：`scanLib` 改为 staging 方案：文件系统遍历期间
> 只把新索引写入 `files_staging`（每 2000 行一个短事务），结束后在一个短事务里
> 「删除该库旧行 → 复制 staging → 清 staging」原子切换。扫描失败仍保留旧索引，但正式
> 表写锁只持续到最后的切换；`scanLib` 成功/失败都会清理本库 staging 行（异常退出遗留
> 的行在下次扫描开始时清理）。

**风险等级：P2（中高）**

**涉及文件：** `server/index.go` 第 368---479 行

`scanLib()` 的流程大致是：

``` text
Begin Transaction
    ↓
删除该存储库原有索引
    ↓
遍历整个磁盘目录
    ↓
逐批插入 SQLite
    ↓
Commit
```

文件系统遍历期间，SQLite
写事务一直处于打开状态。如果存储库有几十万或上百万文件，扫描过程可能持续较长时间。

潜在影响：

-   SQLite 写锁持续时间过长。
-   其他写操作更容易遇到 SQLITE_BUSY。
-   索引刷新和内容索引写入可能相互影响。
-   大型存储库扫描时，后台任务的执行时延增加。

当前使用事务保证扫描失败时不破坏旧索引，这个目标是合理的，不建议简单取消事务。

**改进方案：** 考虑使用 staging 表或临时索引表：

``` text
扫描文件系统
    ↓
写入 staging 数据
    ↓
扫描完成并校验
    ↓
短事务切换正式索引
    ↓
清理 staging
```

这样既能保留失败回滚能力，也可以缩短正式表的写锁占用时间。

#### 问题 7：SQLite Schema 缺少统一版本迁移体系

> **处理结果（2026-11-30，已修复）**：新增 `server/schema_migrations.go`，`index.db` 与
> `space.db` 均使用 `schema_migrations(version,name,applied_at)` 按版本执行迁移；基线
> v1 复用原有幂等 DDL（含 `ensureSpace*Columns`），旧库首次启动自动登记且不改数据。
> 每个迁移独立事务、失败回滚并记录失败版本；真实升级（已有版本 > 0）前用
> `VACUUM INTO` 生成一致快照，升级后执行 `PRAGMA quick_check(1)`（结果只记日志）。
> 新增旧库升级与失败回滚测试。

**风险等级：P2（中）**

**涉及文件：**

-   `server/index.go`
-   `server/space.go`

目前可以看到
`CREATE TABLE IF NOT EXISTS`、`ensureSpaceMessageColumns()`、`ensureSpaceAttachmentColumns()`
等兼容逻辑。这种方式在小规模迭代中方便，但随着功能增加，可能逐渐出现：

-   多处散落的字段迁移。
-   迁移执行顺序难以追踪。
-   老版本数据库缺少明确的结构版本。
-   新版本升级失败后难以判断当前数据库处于什么状态。

**改进方案：**

引入版本化迁移：

``` text
schema_migrations
    version
    applied_at
```

每次启动按版本顺序执行迁移。数据库升级还应包含升级前备份、迁移事务、失败日志、旧版本数据库升级测试和数据库完整性检查。

------------------------------------------------------------------------

## 三、Android 客户端审查

**主要检查文件：**

-   [`MainActivity.kt`](https://github.com/LinTianzun/LinNasPro/blob/main/android/app/src/main/java/com/linnaspro/app/MainActivity.kt)
-   [`LinNasClient.kt`](https://github.com/LinTianzun/LinNasPro/blob/main/android/app/src/main/java/com/linnaspro/app/LinNasClient.kt)
-   [`PlayerActivity.kt`](https://github.com/LinTianzun/LinNasPro/blob/main/android/app/src/main/java/com/linnaspro/app/PlayerActivity.kt)
-   `MainViewModel.kt`
-   `NasRepository.kt`
-   `UploadService.kt`
-   `TransferService.kt`
-   `AndroidManifest.xml`

### 3.1 Activity 和状态管理

#### 问题 8：Android 现代化改造还处于过渡阶段

**风险等级：P2（中）**

当前已经有：

-   `MainViewModel`
-   `NasRepository`
-   `ConnectionStateMachine`
-   `BrowsePathState`
-   `MediaTabController`
-   `TransferTabController`
-   Compose 主题和部分组件

这些是正确方向。

但从代码结构看：

-   `MainViewModel` 当前主要管理 Tab 状态，只有少量代码。
-   `NasRepository` 主要包装少量接口，并且保留
    `val raw: LinNasProClient get() = client`。
-   新旧架构仍然并存，旧 Activity 仍然可以直接调用大型客户端。
-   `MainActivity.kt`、`LinNasClient.kt` 和 `PlayerActivity.kt`
    仍是大型业务文件。

判断：Android 架构处于"渐进式现代化进行中"，还不能算完成 MVVM 和
Repository 层迁移。

**改进方案：**

1.  将连接和登录状态迁入统一状态管理。
2.  将文件浏览状态和操作迁入 Repository。
3.  将上传、下载任务从 Activity 生命周期中解耦。
4.  将媒体播放状态与 UI 控制分离。
5.  新页面优先使用 Compose。
6.  逐步缩小 `LinNasClient` 的职责。

不建议推倒重写。

### 3.2 网络请求与凭据安全

#### 问题 9：Android 普通 API 请求也把 Token 放进 URL

> **处理结果（2026-11-30，已修复）**：`url()` 增加 `withToken` 参数（默认 `false`），普通
> JSON API（get/post/delete/SSE）只通过 `X-Token` 头鉴权；仅媒体/直链类 URL（`rawUrl`、
> `streamUrl`、缩略图、保险箱 raw/thumb/zip、上传分块、空间附件、zip 下载）保留 `?token=`，
> 因为它们由 ExoPlayer / Coil / DownloadManager 等不携带请求头的组件消费。
> `withSession()` 改为使用「会话 token 优先、全局口令兜底」，单用户口令模式不受影响。
> 服务端 `withToken` 本就同时接受头与查询参数，接口契约无变化。

**风险等级：P2（中高）**

**涉及文件：** `LinNasClient.kt`

当前客户端构造 URL 时，会将有效 Token 加入查询参数：

``` kotlin
allQuery["token"] = tk
```

请求构造又会额外加入：

``` kotlin
header("X-Token", st)
```

这意味着很多普通 API 请求同时携带 URL 查询参数中的 Token 和 HTTP Header
中的 Token。

Web 端已经采用普通 API 使用 `X-Token` 的方式，Android 仍然存在额外的 URL
凭据暴露面。虽然服务端已经对审计查询串做了凭据清理，但不能保证反向代理、外部访问日志、网络监控工具等都不会记录
URL 查询参数。

**改进方案：**

-   普通 JSON API 只通过 `X-Token` 传递会话。
-   只有必须使用 URL 的媒体流、图片、视频等请求才考虑特殊凭据机制。
-   对媒体流使用短时效、限定资源范围的播放令牌，尽量避免直接复用长期登录
    Token。
-   对保险箱解锁令牌也采取相同的短时效凭据设计。

### 3.3 Android 上传和下载

#### 问题 10：上传任务使用文件名作为唯一标识

> **处理结果（2026-11-30，已修复）**：`Task` 增加 UUID 字段 `id`，`progress` 与
> 暂停/继续/取消/清理全部改用 `id` 为主键，文件名仅作展示；传输页视图与测速缓存也按
> `id` 索引。恢复 `upload_tasks_v1` 时，旧数据缺 `id` 会自动生成并回写，同名任务不再互
> 相覆盖。

**风险等级：P2（中）**

**涉及文件：** `UploadService.kt`

当前逻辑：

``` kotlin
progress[name] = task
```

恢复任务时也使用：

``` kotlin
progress[t.name] = t
```

如果用户同时从不同目录上传两个同名文件，例如：

``` text
DCIM/Camera/image.jpg
Downloads/image.jpg
```

两个任务会使用相同的 Map Key，可能导致：

-   一个任务覆盖另一个任务的进度记录。
-   取消操作找到错误任务。
-   恢复任务时发生覆盖。
-   任务实际仍在上传，但传输页面无法正确显示。

**改进方案：**

每个上传任务使用 UUID 作为唯一 ID：

``` kotlin
data class Task(
    val id: String,
    val uri: Uri,
    val name: String,
    val size: Long,
    val dir: String
)
```

文件名只作为展示字段。

#### 问题 11：上传和下载队列存在结束阶段的入队竞态

> **处理结果（2026-11-30，已修复）**：上传与下载服务把「入队启动」和「队列取空退出」放
> 在同一把 `schedulerLock` 下判定；退出前在锁内确认队列为空并记下 `lastStartId`，用
> `stopSelf(startId)` 停止——若期间又收到新的启动命令，startId 不匹配就不会停掉服务，新
> 调度循环也不会被误杀。`TransferService.running` 由伴生对象改为实例字段，服务重建后可
> 重新启动 worker；前台通知统一在 `onDestroy` 移除。上传侧仍保留「队列空但仍有任务在跑
> 时等待」的逻辑，只是把延时缩短为 100ms。

**风险等级：P2（中高）**

**涉及文件：**

-   `UploadService.kt`
-   `TransferService.kt`

当前队列执行逻辑大致是：

``` text
检查队列为空
    ↓
准备退出 worker
    ↓
running = false
    ↓
停止 Service
```

存在一个竞态窗口：

1.  worker 已经检查到队列为空，但还没有执行 `running = false`。
2.  用户此时又加入一个任务。
3.  `enqueue()` 调用 `kick()`，发现 `running = true`，不启动新 worker。
4.  旧 worker
    已经准备退出，新任务可能留在队列里，直到下一次任务入队或服务重新启动才有机会执行。

**改进方案：**

将任务队列生命周期改为明确状态机：

``` text
STOPPED
    ↓
RUNNING
    ↓
DRAINING
    ↓
检查队列与活动任务
    ↓
原子化切换 STOPPED
```

入队操作和 worker 退出操作必须协调，不能只依靠一个普通 Boolean 判断。

建议分别增加上传和下载的并发压力测试，重点模拟：

-   最后一项任务刚完成时新增任务。
-   多任务同时取消。
-   服务销毁时新增任务。
-   Android 系统回收进程后恢复任务。

### 3.4 Android 播放器

当前播放器已经实现：

-   Media3 / ExoPlayer
-   Range 播放
-   本地缓存
-   转码兜底
-   字幕
-   续播
-   自动连播
-   画中画
-   播放进度跨设备同步

建议下一阶段将 `PlayerActivity` 中的逻辑逐渐分离：

  模块                 建议职责
  -------------------- --------------------------
  PlayerController     播放、暂停、跳转、倍速
  PlaybackRepository   播放进度读写
  MediaSourceFactory   在线、本地、转码数据源
  SubtitleController   字幕加载和切换
  PlaybackSession      当前播放媒体和时间轴状态

特别是转码播放时，当前存在
`transcodeBaseMs`、`logicalPosition()`、`reloadTranscode()`
等多处时间轴处理。建议补充专门测试，覆盖连续跳转、切集、转码重新加载和服务端续播进度一致性。

------------------------------------------------------------------------

## 四、Web 管理端审查

**主要检查文件：**

-   [`client.ts`](https://github.com/LinTianzun/LinNasPro/blob/main/web/src/api/client.ts)
-   [`router.ts`](https://github.com/LinTianzun/LinNasPro/blob/main/web/src/router.ts)
-   [`auth.ts`](https://github.com/LinTianzun/LinNasPro/blob/main/web/src/stores/auth.ts)
-   [`uploader.ts`](https://github.com/LinTianzun/LinNasPro/blob/main/web/src/lib/uploader.ts)
-   `stores/app.ts`
-   `features/browse/BrowseView.vue`
-   `features/vault/VaultView.vue`
-   `components/layout/NotificationBell.vue`

### 4.1 已有设计

Web 端整体结构比较集中：

-   Vue 3 + TypeScript
-   Pinia
-   Vue Router
-   API Client 统一请求
-   401 统一处理
-   功能页面懒加载
-   上传逻辑与 UI 分离
-   业务功能按 features 组织

### 4.2 问题 12：API 类型和服务端结构仍然是人工维护

> **状态（2026-12-01）：已部分修复。** 新增服务端路径级契约测试 `server/api_contract_test.go`：
> 扫描 Web（`web/src`）与 Android（`android/app/src/main/java`）源码里的 `/api/...` 调用，
> 核对是否存在于 `apiRoutes` 或 `api.go` 直接注册的路径；接口改名 / 客户端写错路径会让
> `go test ./...` 直接失败。字段级契约（OpenAPI → TS / Kotlin 类型生成）涉及构建链改造，
> 仍列为后续决策；本轮同时修正了 Web 5 MiB 分块常量与服务端 16 MiB 上限的文档说明。

**风险等级：P2（中）**

目前 Web 端通过：

``` ts
api<T>(path, opts)
```

传入泛型，接口模块自行定义返回类型。这种方式能提供开发体验，但泛型本身并不能验证服务器真实返回的数据。

例如服务端增加字段、改变字段含义或者修改枚举值时，Web 端的 TypeScript
类型不会自动更新。Android 端又采用另一套 `JSONObject`
解析方式，容易出现三端各自兼容、各自降级的情况。

**改进方案：**

引入 OpenAPI：

``` text
Go API
    ↓
OpenAPI Schema
    ├── TypeScript Client / Types
    ├── Kotlin Models
    └── API Contract Tests
```

不要再让三端各自手动维护相同的数据结构。

### 4.3 问题 13：Web Token 存储依赖 localStorage

> **状态（2026-12-01）：已缓解（CSP）。** 内嵌 Web UI 的 HTML 文档由 `server/ui_handler.go`
> 下发 CSP（`default-src 'self'`、`script-src 'self'`、`connect-src 'self'` 等），
> 脚本只能加载同源构建产物，显著缩小 XSS 注入后的执行面；分享页 / 配对页仍用内联脚本，
> 不经该 handler，不受影响。登录 Token 仍保存在 localStorage（为兼容多标签页与旧会话，
> 本轮不改存储方式）；HttpOnly Cookie 方案需要服务端登录 / 中间件与 Android 客户端同时
> 兼容，列为后续决策。

**风险等级：P2（中）**

**涉及文件：** `web/src/stores/auth.ts`

当前登录 Token 保存在：

``` ts
localStorage.setItem(LS_TOKEN, token)
```

这是一种常见 SPA 实现方式，但有明确安全前提：页面一旦出现
XSS，恶意脚本就可能读取登录 Token。

**改进方案：**

-   严格控制 HTML 内容的渲染来源。
-   对文件名、消息正文、分享内容等动态内容进行安全处理。
-   逐步引入 CSP。
-   评估使用 HttpOnly Cookie 的部署模式。
-   如果继续使用 Token，尽量缩短高权限会话的暴露时间。

服务端当前明确没有 CSP，`securityHeaders()`
中也有相关注释。建议先梳理内嵌 UI 的脚本和样式加载方式，再制定
CSP，而不是直接添加严格策略导致页面功能损坏。

### 4.4 问题 14：全局轮询缺少请求重叠控制

> **状态（2026-12-01）：已修复。** `web/src/stores/app.ts` 为健康检查、对话空间未读、
> 通知中心分别增加 in-flight 标记与 `AbortController`：同类请求未返回时不会叠加下一次；
> 页面隐藏时中止未读 / 通知请求，`visibilitychange` 切回可见或 `online` 恢复时立即刷新；
> `stopPolling` 会清除定时器、移除监听并中止在途请求。新增 `web/src/stores/app.test.ts`
> 覆盖「不重复发起 / 结束后可继续 / 停止时中止」三种行为。

**风险等级：P3（优化建议）**

**涉及文件：** `web/src/stores/app.ts`

目前：

-   服务健康状态每 30 秒刷新。
-   对话空间未读数每 10 秒刷新。
-   通知中心每 30 秒刷新。
-   页面不可见时会跳过部分轮询。

如果请求耗时超过轮询间隔，可能出现同一个接口多个请求同时进行。

**改进方案：**

为每类轮询增加：

-   in-flight 标记。
-   AbortController。
-   页面离开时取消请求。
-   网络恢复后立即刷新。
-   失败退避策略。

另外建议增加关键组件的 Vue Test Utils
测试和端到端测试。当前测试目录已经有不少工具函数测试，但组件交互和真实
API 流程的覆盖仍然值得加强。

------------------------------------------------------------------------

## 五、三端联动审查

### 5.1 对话空间消息同步存在事件丢失窗口

> **状态（2026-11-30）：已修复。** 已调整为「先 `subscribe`、后读 `latest`」：两步之间发布的事件要么被 catchup 覆盖，要么已进入订阅通道；事件循环中 `seq <= latest` 的推送直接跳过，避免与 catchup 重复。新增 `space_events_test.go` 验证订阅建立后新消息能即时推送。

**风险等级：P2（中高）**

**涉及文件：**
[`server/space_events.go`](https://github.com/LinTianzun/LinNasPro/blob/main/server/space_events.go)

当前 `handleSpaceEvents()` 大致是：

``` go
latest, _ := sp.latest(owner)

// 设置 SSE 响应头

sub := s.spaceEvents.subscribe(owner)
```

问题是读取最新消息序号和注册 SSE 订阅者之间存在时间窗口。

例如：

``` text
A：查询数据库，最新序号为 100
B：另一台设备发送消息，序号变成 101
C：服务端广播 101
D：当前客户端注册 SSE 订阅
```

由于 C 发生在 D 之前，客户端无法收到该事件；而建立连接时发送的 catchup
也只知道序号 100。这可能导致客户端没有及时发现新消息。

**改进方案：**

调整为：

``` text
注册 SSE 订阅
    ↓
读取数据库最新序号
    ↓
与客户端 after 比较
    ↓
发送 catchup
    ↓
持续接收事件
```

还要确保：

-   重连后能够补齐遗漏消息。
-   SSE 重复事件不会产生重复消息。
-   消息删除事件也能正确同步。
-   同一账号不同设备之间不会串数据。

### 5.2 三端接口契约需要统一

**风险等级：P2（中）**

当前三端接口维护方式：

  项目      现状
  --------- ---------------------------
  Go        handler 直接解析 JSON
  Web       手动维护 TypeScript 接口
  Android   主要通过 JSONObject 解析
  测试      各端有自己的单元测试
  契约      缺少统一生成的 API Schema

建议优先统一这些协议：

1.  登录和会话。
2.  文件列表与文件信息。
3.  上传初始化、分块、状态、完成和取消。
4.  下载 Range 和续传。
5.  保险箱解锁与文件操作。
6.  对话空间消息、附件和 SSE。
7.  通知中心。
8.  播放进度。
9.  版本检查与升级。

特别提醒：Go 上传分块最大值目前是 16 MiB，而 Web 客户端使用 5 MiB
分块。这并不意味着上传已经不兼容，因为客户端分块小于服务端上限；但协议文档、服务端响应字段和各端常量应该明确区分"服务端最大允许值"和"客户端实际采用值"。

### 5.3 HTTP 明文传输是部署安全边界

> **状态（2026-12-01）：已修复（文档 + 提示）。** README 与 `server/README.md` 新增「部署与安全边界」说明（仅可信局域网 / Tailscale、公网走 HTTPS 反向代理、不要关闭证书校验）；服务端启动日志增加一行明文 HTTP 安全提示。Android 1.8.43（versionCode 52）在手动输入服务器地址的弹层中，若主机为公网 IP / 公网域名则显示 `lDanger` 颜色的非阻断提示；局域网、回环、CGNAT / Tailscale（100.64/10 与 `*.ts.net`）、`.local/.lan/.home` 不提示。`NetworkSafety` 纯逻辑并有单测。仍不内置 TLS：HTTPS 需由部署侧反向代理提供。

**风险等级：P1（条件性高风险）**

**涉及文件：**

-   `server/main.go`
-   `android/app/src/main/AndroidManifest.xml`
-   Android 网络客户端

服务端目前通过普通 HTTP 监听端口，Android Manifest 中：

``` xml
android:usesCleartextTraffic="true"
```

允许明文 HTTP 通信。

这可能是为了方便局域网直连和手机配对，但如果用户通过不可信 Wi-Fi
或直接暴露公网访问，账号密码、会话 Token
和文件传输就存在被网络观察者截获的风险。

**改进方案：**

-   默认建议局域网或 Tailscale 私有网络使用。
-   不建议将当前 HTTP 端口直接暴露在公网。
-   如需公网访问，使用 HTTPS 反向代理或后续引入可靠的 TLS 方案。
-   Android 对服务器地址的安全状态进行提示。
-   不要通过关闭证书校验来解决 HTTPS 连接问题。

------------------------------------------------------------------------

## 六、产品规划：下一阶段优先级

结合当前代码，建议按以下顺序安排。

### P0：安全与数据可靠性

**建议立即推进**

-   [x] `/api/fs/dirs` 权限收紧。（2026-11-30 已修复，见 2.1 问题 1）
-   [x] 普通文件 API 统一真实路径检查。（2026-11-30 已修复，见 2.1 问题 2）
-   [ ] 默认管理员强制改密由服务端执行。
-   [x] 上传会话增加创建者归属。（2026-11-30 已修复，见 2.2 问题 4）
-   [ ] HTTP 公网暴露风险提示与部署安全说明。
-   [x] 文件移动复制失败回滚和一致性检查。（2026-11-30 已修复，见 2.2 问题 5）

### P1：跨设备可靠性

**紧接着推进**

-   [x] 修复对话空间 SSE 订阅竞态。（2026-11-30 已修复，见 5.1）
-   [x] Android 上传任务改用 UUID。（2026-11-30 已修复，见 3.3 问题 10）
-   [x] 修复上传和下载队列退出竞态。（2026-11-30 已修复，见 3.3 问题 11）
-   [ ] 统一上传下载状态机。
-   [ ] 增加跨设备消息同步测试。
-   [ ] 增加文件完整性校验。

### P2：工程架构治理

**稳定性完成后推进**

-   [ ] 建立 OpenAPI 契约。
-   [x] SQLite 版本化迁移。（2026-11-30 已修复，见 2.3 问题 7）
-   [x] 优化全量索引事务。（2026-11-30 已修复，见 2.3 问题 6）
-   [ ] Android Repository / ViewModel 迁移。
-   [ ] Web 组件测试和 E2E。
-   [ ] CSP 和 Token 传递方式优化。

### P3：产品能力扩展

**后续迭代**

-   [ ] PC 文件夹双向同步。
-   [ ] 文件历史版本。
-   [ ] 上传收集箱。
-   [ ] 家庭媒体中心。
-   [ ] AI 私有知识库。
-   [ ] Docker / Linux。

### 推荐的 8 周实施安排

  时间      核心任务                     验收目标
  --------- ---------------------------- --------------------------------------
  第 1 周   权限、默认管理员、文件路径   安全边界测试通过
  第 2 周   上传会话、移动复制           多用户和异常中断测试通过
  第 3 周   SSE 与 Android 任务队列      跨设备同步稳定
  第 4 周   上传下载协议统一             Web/Android 互操作测试通过
  第 5 周   OpenAPI                      三端模型能够统一生成
  第 6 周   SQLite 优化                  大规模索引任务不长时间阻塞写入
  第 7 周   Android 架构迁移             新业务不再依赖 Activity 直接操作网络
  第 8 周   Web 测试与整体回归           核心流程自动化测试通过

------------------------------------------------------------------------

## 七、目前值得保留的技术成果

  模块       当前已有基础                            评价
  ---------- --------------------------------------- --------------
  Go 权限    统一鉴权、角色模型、未知路由拒绝        基础不错
  会话管理   TokenHash 持久化、闲置超时、吊销        值得保留
  SQLite     WAL、索引、FTS5、索引自愈               基础不错
  保险箱     AES-GCM、信封加密、随机 CEK             设计方向正确
  ZIP 解压   路径限制、符号链接拒绝、大小限制        值得保留
  Web        Vue 3、Pinia、懒加载、统一 API Client   架构清晰
  Android    Media3、上传下载服务、Repository 迁移   具备演进基础
  对话空间   SQLite、账号隔离、SSE、附件管理         产品价值较高

特别是保险箱的密钥管理、ZIP 解压安全限制和 WebDAV
真实路径检查，说明项目已经有比较明确的安全意识。下一步要做的是将这些保护措施推广到所有相关接口，而不是只存在于某些模块。

------------------------------------------------------------------------

## 八、建议的下一轮代码审查清单

### 批次 A：Go 安全边界与文件系统

**优先级最高**

-   `api.go`、`security.go`、`store.go`
-   `fsops.go`、`upload.go`、`webdav.go`
-   `vault*.go`、`trash.go`、`zip*.go`

目标：检查每个文件读写入口是否绕过权限、路径、保险箱和回收站边界。

### 批次 B：Android 生命周期和传输

-   `MainActivity.kt`
-   `LinNasClient.kt`
-   `PlayerActivity.kt`
-   `UploadService.kt`
-   `TransferService.kt`
-   `OfflineDownloader.kt`

目标：检查生命周期、任务恢复、并发、取消、网络失败和播放器状态恢复。

### 批次 C：Web 页面和三端 API

-   `web/src/api`
-   `web/src/stores`
-   `web/src/features`
-   Go 路由与 Android API 调用

目标：建立完整接口矩阵，核对请求方法、参数、返回字段、权限和版本兼容。

### 批次 D：测试和产品规划

-   Go 单元测试与集成测试
-   Android 单测与 UI 测试
-   Web Vitest 与 E2E
-   CI 工作流和发布流程

目标：建立每次发布都能执行的三端回归测试体系。

------------------------------------------------------------------------

## 九、最终判断与执行建议

LinNasPro
当前已经具备继续发展为完整个人私有云的技术基础，但下一阶段最重要的是把"功能能用"提升到"在异常、并发、多用户和跨设备情况下也可靠"。

**当前最优先的三个动作：**

1.  修复服务器绝对路径浏览、符号链接边界和默认管理员强制改密。
2.  修复对话空间 SSE、Android 上传下载队列的并发问题。
3.  建立 OpenAPI，让 Go、Android、Web 不再依赖人工维护接口契约。

这三个方向完成后，再推进 PC
同步、文件版本管理和媒体中心，会比现在直接开发新功能更稳妥。

> **审查声明：** 本轮没有对 GitHub
> 仓库进行任何写操作。上述问题均为静态代码审查发现，尚未执行利用验证或完整运行时复现。下一步应先围绕
> P1 项目补充针对性测试，再决定修复方案和实施顺序。
