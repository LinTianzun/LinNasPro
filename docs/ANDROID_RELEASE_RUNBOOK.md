# Android 发版手册（RELEASE RUNBOOK）

> 面向：给 Android 客户端出**正式包**并让「App 内检查更新」能发现它。
> 当前版本：**1.9.55 / versionCode 157**（`android/app/build.gradle.kts`）。
> 配套文档：[RELEASING.md](../RELEASING.md)（两组件通用发版与签名原理）、[ANDROID_TESTING.md](../ANDROID_TESTING.md)（自动化测试 + 真机验收清单）、[ANDROID_ACCEPTANCE_SIGNOFF.md](ANDROID_ACCEPTANCE_SIGNOFF.md)（本次改版签收表）、[ANDROID_QUALITY_BACKLOG.md](ANDROID_QUALITY_BACKLOG.md)（质量待办）。
>
> 本文只讲**照着敲就能出包**的顺序。原理、历史与两组件差异看 RELEASING.md 与 CHANGELOG.md。
>
> 命令环境：默认 **Git Bash（MSYS）**；需要 PowerShell 的地方会单独标注。下文中
> `<repo>` = 你当前的仓库根（主仓库 `E:/project/LinNasPro`，或 worktree `E:/project/LinNasPro/.agents/worktrees/<分支名>`）。

---

## 0. 前置条件

### 0.1 工具与版本

| 工具 | 要求 | 校验命令 |
|---|---|---|
| JDK | 17+ | `java -version` |
| Gradle | 用仓库内 Wrapper 8.7，**不要**装全局 Gradle | `grep distributionUrl android/gradle/wrapper/gradle-wrapper.properties` |
| Android SDK | platform 34 / build-tools 34.0.0 | `ls "$LOCALAPPDATA/Android/Sdk/build-tools"` |
| PowerShell | 5.1+（脚本用 `Set-StrictMode -Version Latest`） | `powershell -NoProfile -Command '$PSVersionTable.PSVersion.ToString()'` |
| Git | 任意近三年版本 | `git --version` |

`android/local.properties` 里的 `sdk.dir` 必须指向本机 SDK（该文件已被 `.gitignore` 忽略，不进库）。

### 0.2 产物落点（固定命名，别自创）

脚本 `scripts/release.ps1` 产出的文件名是**服务端与 App 检查更新共同依赖的契约**：

```
release/
├─ linNasPro-<版本>-release.apk                        # 本次要产出的正式包
├─ linNasPro-<版本>-release.apk.sha256                 # 同名校验文件
└─ android-version.json                                # {versionName, versionCode, file, notes}
```

- 版本号取自 `android/app/build.gradle.kts`，文件名里是 **`linNasPro`（小写 l 开头）**，不是 `LinNasPro`。
- `android-version.json` 的 `file` 必须与 APK 文件名**完全一致**；服务端 `GET /api/app/version` 读的就是这两个文件。
- `release/` 整个目录被 `.gitignore` 忽略，**产物永远不进 git**。

### 0.3 在 worktree 里发版（本仓库常用）

```bash
cd /e/project/LinNasPro/.agents/worktrees/android-ui-redesign
git status --short          # 必须干净；有改动先提交
git log --oneline -1        # 确认是你要发的那次提交
```

注意两点：

1. `release/` 目录是**每个 worktree 各一份**（被忽略，不共享）。所以在 worktree 里出的包，
   要手动同步到主仓库 `release/`（见 §4），否则服务端与下载页看不到新版本。
2. `android/keystore/` 与 `android/keystore.properties` 同样被忽略、**不随 worktree 共享**。
   新 worktree 里若没有这两个文件，`-Release` 会直接报错退出（见 §9）。

### 0.4 三分钟速查（TL;DR）

```bash
# 1) 改版本号（§1）  2) 提交（§6）  3) 出包（§3）
powershell -NoProfile -ExecutionPolicy Bypass -File ./scripts/release.ps1 -AndroidOnly -Release
# 4) 校验 + 同步产物（§3.3 / §4）
cd release && sha256sum -c linNasPro-1.9.55-release.apk.sha256 && cd ..
cp release/android-version.json release/linNasPro-1.9.55-release.apk \
   release/linNasPro-1.9.55-release.apk.sha256 /e/project/LinNasPro/release/
# 5) 真机验收（§5）  6) main 快进并推送（§7）
```

---

## 1. 版本号 7 处同步 + CHANGELOG 新段

Android 版本号不是单一来源：`release.ps1` 从 `build.gradle.kts` 读，但**所有对外文档里的那句版本描述都要跟着改**，
否则 `AGENTS.md`、`README.md` 与实际包不一致，会误导下一个开发者（也是 `design-tokens` 之类 CI 检查不出来的地方）。

### 1.1 逐处对照表

| # | 文件 | 位置 | 本次（1.9.55 / vc157）应形如 |
|---|---|---|---|
| 1 | `android/app/build.gradle.kts` | :45 `versionCode` / :46 `versionName` | `versionCode = 157` / `versionName = "1.9.55"` |
| 2 | `AGENTS.md` | :32 组件版本表「Android 客户端」行 | `1.9.55（versionCode 157）` |
| 3 | `README.md` | :7 版本说明句 | 同句内的 Android 版本 |
| 4 | `RELEASING.md` | :10 版本表 | 同上 |
| 5 | `docs/ARCHITECTURE.md` | :3 文档头版本行 | 同上 |
| 6 | `docs/DEVELOPMENT_STATUS.md` | :12 `## 版本` 节 | 同上 |
| 7 | `PLAN.md` | :5 「当前组件版本」引用行 | `Android 客户端 **1.9.55**（versionCode 157）` |

> 行号会随文档改动漂移，以内容为准；**versionCode 必须严格 +1**（App 内检查更新靠它比较大小），
> versionName 按 `<主>.<次>.<修订>` 递增，两者互不推算、但同一版本内保持一致。

### 1.2 改完自检（一条命令确认没有漏改）

```bash
cd /e/project/LinNasPro/.agents/worktrees/android-ui-redesign
grep -n "1\.9\.5[0-9]" android/app/build.gradle.kts AGENTS.md README.md RELEASING.md \
  docs/ARCHITECTURE.md docs/DEVELOPMENT_STATUS.md PLAN.md
grep -n "versionCode" android/app/build.gradle.kts     # 确认只剩新值
```

预期：除历史 CHANGELOG 与「历史/已完成」性质的段落外，不再出现**旧版本号**。发现旧值就说明漏改。

### 1.3 CHANGELOG 新段

在 `CHANGELOG.md` **最上方**插入新段（旧的留在下面作历史）：

```markdown
## 未发布（Android 1.9.55，2026-12-04）

- 一句话说明用户能感知的变化（功能点）。
- 一句话说明改动面/风险（例如「仅文案资源化，无逻辑变更」）。
```

- 发版前用 `## 未发布（Android <版本>，<yyyy-mm-dd>）`；版本真正对外后改成 `## Android <版本>（<yyyy-mm-dd>）`。
- 每条一句、面向用户，不写内部类名与提交号；条数与实际改动对齐，别攒成一坨。

---

## 2. 提交前自检（测试 + 守卫）

```bash
cd android
./gradlew.bat --no-daemon :app:testDebugUnitTest        # Windows / PowerShell: .\gradlew.bat ...
# 或 Git Bash 里也可以写：./gradlew.bat --no-daemon :app:testDebugUnitTest
```

必须绿的三类守卫用例（都在 `android/app/src/test/java/com/linnaspro/app/`）：

| 测试 | 守什么 | 失败怎么办 |
|---|---|---|
| `architecture/I18nGuardTest` | 中文字面量**不得超出** `src/test/resources/i18n-baseline.txt` 的逐文件预算（当前合计 625 处 / 48 文件） | 新文案走 `strings.xml`；确实要留在代码里才提升该文件预算 |
| `architecture/DataAccessGuardTest` | 数据访问必须走统一入口，禁止绕过 | 按用例提示改调用点，别加豁免 |
| `architecture/RootAccessGuardTest` | 根路径/虚拟路径访问必须经 `Config.Resolve` 校验 | 同上，禁止拼裸路径 |

> 说明：i18n 的终态目标是 0 处，但**当前预算是 625 处 / 48 文件**（基线文件头写着合计值）。
> 守卫的意义是「不增长」，不是「已经清零」。

Lint（第一次跑会吐出一批历史告警，属正常）：

```bash
cd android && ./gradlew.bat --no-daemon :app:lintDebug
# 报告：android/app/build/reports/lint-results-debug.html
```

截图回归（Roborazzi 1.43.1，JVM 内跑，无需真机/模拟器）：

```bash
cd android
./gradlew.bat --no-daemon :app:recordRoborazziDebug   # 重录基准图（改过 UI 之后跑）
./gradlew.bat --no-daemon :app:verifyRoborazziDebug   # 与基准图比对（基准图入库后接入）
```

- 用例：`android/app/src/test/java/com/linnaspro/app/snapshot/SnapshotTest.kt`，覆盖 6 屏——首页 / 文件 / 媒体页头 / 传输任务卡 / 我的 / 回收站（媒体网格与传输页仍是 View 实现，暂只快照 Compose 页头/任务卡）。
- 产物目录：`android/app/build/snapshots/` → `home.png`、`files.png`、`media.png`、`transfer.png`、`me.png`、`trash.png`。`build/` 已在忽略列表，**不要提交**。
- 流程：改 UI → `recordRoborazziDebug` 重录 → 人工确认新图无误 → 再把基准图放入入库目录并开启 `verifyRoborazziDebug`。
- 注意：首次运行会下载 Roborazzi 依赖与 Robolectric `android-all`（后者走 `-ProbolectricRepo`，默认阿里云镜像）；若插件与 AGP 8.5.2 不兼容，把 `android/build.gradle.kts` 与 `app/build.gradle.kts` 的 `1.43.1` 一起回退到 `1.26.0`。

---

## 3. 构建正式包

### 3.1 用脚本一键出包（推荐，唯一正式路径）

```bash
cd /e/project/LinNasPro/.agents/worktrees/android-ui-redesign
powershell -NoProfile -ExecutionPolicy Bypass -File ./scripts/release.ps1 -AndroidOnly -Release
```

`-AndroidOnly` 时脚本只做 Android 半边：`:app:assembleRelease` → 拷 APK 到 `release/` →
写 `.sha256` → 写 `android-version.json`。**不会**跑 `go test` / `go vet` / 服务端打包
（这些只在不带 `-AndroidOnly` 时执行，服务端的测试由 `.github/workflows/ci.yml` 负责）。

常见退出原因（都是脚本主动拦，不是 bug；报错原文可直接搜）：

| 报错原文（片段） | 含义 | 处理 |
|---|---|---|
| `Release artifact(s) already exist:` | 该版本产物已在 `release/` | 确认是**有意重做**才加 `-Overwrite`，否则递增版本号 |
| `release 签名未配置。请任选一种方式后重试` | `-Release` 需要正式签名，但环境变量与 `android/keystore.properties` 都不完整 | 按 §9 配好（**不要**用 `-AllowDebugSigning` 出正式包） |
| `Choose at most one of -ServerOnly and -AndroidOnly.` | 两个范围开关互斥 | 只留 `-AndroidOnly` |
| `-Release only applies to the Android build` | `-Release` 与 `-ServerOnly` 冲突 | 去掉 `-ServerOnly` |
| `Could not read the Android versionName/versionCode from app/build.gradle.kts.` | `build.gradle.kts` 里版本声明被改成了脚本正则认不出的写法 | 保持 `versionCode = <数字>` 与 `versionName = "<x.y.z>"` 的原样式 |

### 3.2 手动跑 Gradle（仅用于排查，不产出正式产物）

```bash
cd android
./gradlew.bat --no-daemon :app:testDebugUnitTest :app:assembleRelease   # Windows
# Linux / macOS / CI（仓库只跟踪 gradlew.bat，Linux 上需先补 gradlew 启动脚本，见 .github/workflows/android-ci.yml）：
./gradlew --no-daemon :app:testDebugUnitTest :app:assembleRelease
```

产物在 `android/app/build/outputs/apk/{debug,release}/`。手跑出来的 APK **不要**手动拷进 `release/`，
否则 `android-version.json` 与 `.sha256` 会与文件不一致——正式路径只走 §3.1。

### 3.3 校验产物（三条都要过）

```bash
cd /e/project/LinNasPro/.agents/worktrees/android-ui-redesign/release
ls -l linNasPro-1.9.55-release.apk*        # 应有 apk 与 apk.sha256
sha256sum -c linNasPro-1.9.55-release.apk.sha256   # 输出 OK
cat android-version.json                    # file 字段必须等于上面的 apk 文件名

# 签名证书确实来自正式 keystore（而不是 debug 证书）
"$LOCALAPPDATA/Android/Sdk/build-tools/34.0.0/apksigner.bat" verify --print-certs \
  linNasPro-1.9.55-release.apk | head -5
# （PowerShell 等价写法：& "$env:LOCALAPPDATA\Android\Sdk\build-tools\34.0.0\apksigner.bat" verify --print-certs <apk>）
```

参考量级：release 包约 **6.6 MB**（R8 + 资源压缩 + 仅 arm64-v8a/x86_64）；若突然变 20 MB 左右，
说明**退化成了 debug 签名或没开压缩**，必须查 `build.gradle.kts` 的 `release` 块与签名配置。

---

## 4. 把产物同步到主仓库 `release/`

worktree 里出的包只存在于 worktree 的 `release/`；服务端与下载页看的是**主仓库**的 `release/`：

```bash
cd /e/project/LinNasPro/.agents/worktrees/android-ui-redesign
cp release/android-version.json \
   release/linNasPro-<版本>-release.apk \
   release/linNasPro-<版本>-release.apk.sha256 /e/project/LinNasPro/release/
```

> 三件必须**同一批**拷贝。只拷 APK 不拷 json → 客户端检查更新仍指向旧文件；只拷 json 不拷 APK → 更新下载 404。
> 旧的 APK 建议保留一份（回滚用），别急着删。

同步后立刻验证（服务端在跑的话）：

```bash
curl -s http://127.0.0.1:52780/api/app/version
```

返回的 `versionName/versionCode` 应为新值、`file`/`url` 指向新文件名。若仍是旧值：
确认服务端进程读过的是主仓库目录（不是 worktree），必要时重启服务端。

---

## 5. 真机安装与验收

### 5.1 debug → release 首次安装必须卸载

debug 包与 release 包**签名不同**（debug 用 Android debug 证书），覆盖安装必然失败：

```
INSTALL_FAILED_UPDATE_INCOMPATIBLE: Package com.linnaspro.app signatures do not match
```

正确顺序：

```bash
adb uninstall com.linnaspro.app           # 卸载会清掉本地数据库/偏好/离线缓存
adb install -r /e/project/LinNasPro/release/linNasPro-1.9.55-release.apk
```

- 卸载前先备份需要的数据（若有），并提醒自己：**App 内「检查更新」下载的包如果一直是 debug 包，
  首次切到 release 包也必须先卸载。**
- 之后同签名的新版本就可以直接 `adb install -r` 覆盖升级。

### 5.2 让 App 内检查更新能发现新版本

1. 主仓库 `release/` 已放好 APK + json（§4）；
2. 手机连同一局域网，App 指向运行中的服务端；
3. 「设置 → 关于 → 检查更新」应提示新版本，且显示新 versionName。

若客户端提示「已是最新」：先比对版本号——`versionCode` 必须比手机上装的那份**大**，同版本重打包不会提示更新。

### 5.3 发版前真机签收

按 [ANDROID_ACCEPTANCE_SIGNOFF.md](ANDROID_ACCEPTANCE_SIGNOFF.md) 走 12 条主路径（附录 10 项关注项按需覆盖），
填完把该文件提交进 `docs/`。建议顺序：**先出包 → 真机签收 → 再同步 `release/` 与推送 main**，
这样「已发布」的包一定是过验收的那一份。

---

## 6. 提交消息约定

本仓库用 **Conventional Commits + 中文描述**，历史提交可作模板：

```
fix(android): 关于秒表版本、生物识别走新设置页、会话页线程修复（1.9.55 / vc157）
feat(android): 传输页质感升级——主色渐变总览卡、渐变任务行与图标砖（1.9.53）
chore(release): 启用正式 release 签名与 R8/资源压缩瘦身（1.9.54 / vc156）
docs(android): 任务清单补记 V7-01~03（二级页重绘/主题提色/图片查看器）
```

规则：

| 项 | 约定 |
|---|---|
| 格式 | `type(scope): 概述（<版本号> / vc<versionCode>）` |
| type | `feat` 新功能 / `fix` 修复 / `perf` 性能 / `refactor` 重构 / `test` 测试 / `docs` 文档 / `chore` 杂务与发版 |
| scope | `android`、`release`、`docs`、`server`、`web`；涉及多组件用最外层那个 |
| 版本后缀 | 改 Android 代码或出包的提交**必须**带 `（<版本号> / vc<versionCode>）`；纯文档可不带 |
| 正文 | 多条改动用 `- ` 分条，写「改了什么 + 为什么」，不写调试过程与尝试过的失败方案 |
| 禁止 | 密码 / token / keystore 口令 / 会话串 / 内网密钥路径；大段复制日志；`wip`、`临时`、`.` |

一次提交聚焦一件事：版本号同步 + CHANGELOG + 出包可以合在一起（发版提交），但**不要把功能改动塞进发版提交**。

---

## 7. `main` 快进与推送

发布分支（如 `android-ui-redesign`）通常**领先** `main`，收尾时把 `main` 快进过去：

```bash
git status --short                     # 必须是空输出
git log --oneline -1                   # 确认要发布的提交

# 安全性前置：main 必须是 HEAD 的祖先（即可以快进，无分叉）
git merge-base --is-ancestor main HEAD && git branch -f main HEAD
```

⚠️ 在 **worktree** 场景下 `git branch -f main HEAD` 常会失败：

```
fatal: cannot force update the branch 'main' checked out at '/e/project/LinNasPro'
```

因为主仓库工作区正检出着 `main`。两条替代做法（任选）：

```bash
# A. 在 worktree 里直接快进远端 main（推荐；前提同上，无分叉）
git push origin HEAD:main

# B. 到主仓库工作区做快进
cd /e/project/LinNasPro
git merge --ff-only android-ui-redesign
git push origin main
```

推送前后各跑一次 `git log --oneline -3 origin/main` 确认远端指针正确；**不要** `git push --force`。

---

## 8. 失败回滚

按失败发生的位置分四种，越靠后越贵：

| 阶段 | 现象 | 处理 |
|---|---|---|
| 构建失败 | gradle / release.ps1 非零退出 | 修代码后重跑；不要用 `-Overwrite` 覆盖上一版**已发布**的包 |
| 出包成功、未同步 | `release/` 里多了新文件，主仓库没动 | 直接删掉新产物（`release/.staging-*` 残留也可删），回到能用版本 |
| 已同步产物、未推送 main | 服务端已能下发新版本 | 把 `release/` 里**三件文件同时回退**到旧版本（APK + sha256 + android-version.json），或递增版本号出急修包 |
| 已推送 main 并对外 | 用户已能检查到更新 | `git revert <提交>`（**绝不 force push**）；包有问题就递增 versionCode 重发，**不要**同版本重打不同 APK |

必须记住的三条：

1. **产物三件套一起回退**（APK / `.sha256` / `android-version.json`）。任何单件回退都会让客户端拿到 404 或校验失败。
2. **已发布的 APK 不覆盖重发**：同 versionCode 的内容变了，等于「安装同一版本号的不同二进制」，用户端既不提示更新，也会让问题难以定位。要么递增 versionCode，要么别动。
3. 回滚后重发的最小版本号：`versionCode = 已发布最大值 + 1`，versionName 继续递增（不要退回旧号）。

---

## 9. keystore：现状、生成与保管

### 9.1 现状（重要：已有正式 keystore，别重建）

本仓库的正式签名资料是：

```
android/keystore/linnaspro-release.jks     # 正式 keystore（已存在，.gitignore 忽略，不入库）
android/keystore.properties                # 口令与别名（已存在，.gitignore 忽略，不入库）
android/keystore.properties.example        # 只有键名与占位路径的示例（入库）
```

- **重建 keystore = 换签名 = 老用户无法覆盖升级**（只能卸载重装，丢本地数据）。只在「keystore 彻底丢失」时才考虑重建。
- 本文与任何文档**都不记录口令**。口令只在 `android/keystore.properties` 与本机密码管理器里。

### 9.2 新机器生成（仅当确实没有可恢复的 keystore）

```bash
cd /e/project/LinNasPro
mkdir -p android/keystore
keytool -genkeypair -v \
  -keystore android/keystore/linnaspro-release.jks \
  -storetype PKCS12 \
  -alias linnas \
  -keyalg RSA -keysize 2048 -validity 10000 \
  -dname "CN=LinNasPro, OU=LinNasPro, O=LinNasPro, L=Local, ST=Local, C=CN"
```

- 交互式提示输入口令：**存进密码管理器**，别写进任何文件/聊天/提交。
- `-alias linnas` 需与 `keystore.properties` 的 `keyAlias` 一致；`-validity 10000`（约 27 年）。
- 生成后立刻做 §9.4 备份，再做一次 `assembleRelease` 验证能签出来。

### 9.3 `android/keystore.properties` 写法（正斜杠绝对路径）

```properties
storeFile=E:/project/LinNasPro/android/keystore/linnaspro-release.jks
storePassword=<你的口令>
keyAlias=linnas
keyPassword=<你的口令>
```

要点：

| 项 | 说明 |
|---|---|
| 路径分隔符 | 用 **正斜杠 `/`**。反斜杠在 `.properties` 里会被当成转义符，`E:\project` 直接读不到 |
| 绝对路径 | 强烈建议写死本机绝对路径。相对路径会被解析成相对 `android/app/`，很容易指错 |
| 放仓库外 | 想多 worktree 共享一份 keystore，可把 jks 放 `E:/project/LinNasPro/android/keystore/` 这类**仓库外或主仓库固定位置**，properties 指向它 |
| 不入库 | `android/keystore.properties`、`android/keystore/**`、`*.jks` 都已在 `.gitignore`；提交前 `git status --short` 不应看到它们 |
| 环境变量替代 | 也可用 `LINNAS_KEYSTORE_FILE` / `LINNAS_KEYSTORE_PASSWORD` / `LINNAS_KEY_ALIAS` / `LINNAS_KEY_PASSWORD`（CI/脚本场景），env 优先 |

### 9.4 备份与恢复

```bash
# 备份（keystore + 口令说明分开存）
mkdir -p /e/backup/linnaspro-keystore
cp android/keystore/linnaspro-release.jks /e/backup/linnaspro-keystore/
sha256sum android/keystore/linnaspro-release.jks | tee /e/backup/linnaspro-keystore/SHA256SUMS.txt
```

要求：

1. **两处异地**（例如本机备份目录 + 一块离线硬盘/U 盘），其中一处在仓库之外；
2. 口令用密码管理器单独保管（**不要**和 jks 放同一个目录）；
3. 备份后标记版本与日期，并在主仓库外留一条恢复说明（jks 放回 `android/keystore/`，properties 按 §9.3 重建即可）；
4. 每年至少验证一次备份可读：`keytool -list -v -keystore <备份的jks> | head`（能列出证书即可，输入口令时注意别被录屏/日志记录）。

### 9.5 校验签名指纹（装包前后都可做）

```bash
# keystore 的证书指纹
keytool -list -v -keystore android/keystore/linnaspro-release.jks | grep -A1 "SHA256"

# APK 里实际签名的证书指纹，两者必须一致
"$LOCALAPPDATA/Android/Sdk/build-tools/34.0.0/apksigner.bat" verify --print-certs \
  release/linNasPro-1.9.55-release.apk | head -5
# （PowerShell 等价写法：& "$env:LOCALAPPDATA\Android\Sdk\build-tools\34.0.0\apksigner.bat" verify --print-certs <apk>）
```

---

## 10. CI 衔接（`.github/workflows/android-ci.yml`）

- CI 只做 `:app:testDebugUnitTest`、`:app:lintDebug`、`:app:assembleDebug`，**不签名、不发布、不用 secrets**。
- 测试报告与 lint 报告作为产物上传（`android-test-report`、`android-lint-results`），失败时先看产物再看日志。
- 正式包永远在本地签名机由 §3.1 产出；CI 的绿灯只代表「能编译 + 单测过」，**不代表可发布**。
- 首次接入时 lint 会暴露一批历史告警，若它把 CI 变红，按 [ANDROID_QUALITY_BACKLOG.md](ANDROID_QUALITY_BACKLOG.md) 的「lint 基线冻结」处理（先生成 `lint-baseline.xml`，再把 lint 转成硬门禁）。

---

## 附录 A 命令速查

```bash
# 仓库位置（worktree）
cd /e/project/LinNasPro/.agents/worktrees/android-ui-redesign

# 单测（Windows）
cd android && ./gradlew.bat --no-daemon :app:testDebugUnitTest && cd ..

# 出正式包
powershell -NoProfile -ExecutionPolicy Bypass -File ./scripts/release.ps1 -AndroidOnly -Release

# 校验
cd release && sha256sum -c linNasPro-<版本>-release.apk.sha256 && cd ..

# 同步到主仓库
cp release/android-version.json release/linNasPro-<版本>-release.apk \
   release/linNasPro-<版本>-release.apk.sha256 /e/project/LinNasPro/release/

# 真机
adb uninstall com.linnaspro.app     # 仅首次从 debug 切到 release
adb install -r /e/project/LinNasPro/release/linNasPro-<版本>-release.apk

# 快进 main
git merge-base --is-ancestor main HEAD && git push origin HEAD:main
```

## 附录 B 已知坑（踩过就别再踩）

| 坑 | 表现 | 正解 |
|---|---|---|
| 用 debug 包覆盖 release | `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | 先 `adb uninstall`（§5.1） |
| 版本号只改了 `build.gradle.kts` | 文档与包不一致，下一个人按旧号发版 | §1 的 7 处一起改 |
| 只同步 APK 不同步 json | 检查更新提示旧版本 / 下载 404 | 三件套同批拷贝（§4） |
| 同版本重打包 | 客户端「已是最新」 | 递增 versionCode（§8） |
| keystore.properties 用反斜杠 | 构建期 `storeFile` 读不到 | 正斜杠绝对路径（§9.3） |
| worktree 里 `git branch -f main` | `cannot force update ... checked out at` | `git push origin HEAD:main`（§7） |
| 手跑 gradle 后手动拷 APK | `.sha256` / `android-version.json` 与文件不符 | 只用 `release.ps1` 出正式包（§3.1） |
| 把 keystore / 口令提交 | 泄漏且撤销困难 | `.gitignore` 已挡；提交前 `git status --short` 自查 |
