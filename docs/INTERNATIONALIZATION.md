# Android 国际化(i18n)专项

LinNasPro 的 Android 客户端最初只有中文硬编码文案,从 **1.8.82** 起启动国际化专项:**所有界面文案走资源文件**,默认中文、内置英文,后续再加语言只需新增 `values-<lang>/strings.xml`。本文是这个专项的唯一进度与约定入口。

## 应用语言切换

入口在「设置 → 传输与外观 → 语言」,三选一:跟随系统 / 简体中文 / English。

- 实现:`AppCompatDelegate.setApplicationLocales`(appcompat 1.7.0)+ Manifest 的 `AppLocalesMetadataHolderService`(`autoStoreLocales=true`)负责持久化;`locales_config.xml` 让系统设置里也能看到本 App 的语言项。
- 状态归一:`normalizeLanguageTag(tags)` 把系统返回的语言列表折成候选之一(`zh*` → `zh-CN`,`en*` → `en`,其余 → 跟随系统)。
- 新增文案时记得同时进 `values/` 与 `values-en/`,`I18nGuardTest.everyStringHasEnglishTranslation` 会挡住漏翻。

## 现状(1.8.82 起点)

| 项 | 状态 |
|---|---|
| 资源目录 | `android/app/src/main/res/values/strings.xml`(中文,默认)、`values-en/strings.xml`(英文) |
| 词条数 | **297 条**(通用动作、播放器外壳/弹层/设置项、设置五页、回收站、文件行徽标) |
| 已迁移文件 | `ui/player/PlayerRoot.kt`、`PlayerDetailPane.kt`、`PlayerSheets.kt`、`ui/settings/SettingsHomeScreen.kt`、`SettingsConnectionScreen.kt`、`SettingsContentScreen.kt`、`SettingsAppearanceScreen.kt`、`ui/files/FilesHeader.kt`、`ui/files/FilesList.kt`、`ui/trash/TrashScreen.kt`(四期共 365 处文案) |
| 应用名 | `AndroidManifest.xml` 的 `android:label` 改为 `@string/app_name` |
| 系统语言入口 | `android:localeConfig="@xml/locales_config"`(Android 13+ 可在「设置 → 应用 → LinNasPro → 语言」切换中/英) |
| 硬编码基线 | **1290 处 / 59 个 Kotlin 文件**(`android/app/src/test/resources/i18n-baseline.txt`) |
| 自动校验 | `I18nGuardTest` 两道闸:①硬编码中文不得比基线多;②每个词条必须有英文翻译 |

## 约定

1. **先加词条,再写界面**。新增文案必须在 `values/strings.xml` 加 `<string name="...">`,同时补 `values-en/strings.xml` 同名词条 —— 否则 `I18nGuardTest.everyStringHasEnglishTranslation` 失败。
2. **命名**:`<模块>_<含义>`,模块用 `player_` / `files_` / `trash_` / `vault_` / `settings_` / `space_`;跨页复用的通用动作统一用 `action_*`(`action_back`、`action_more`、`action_play`、`action_pause`、`action_selected`、`action_prev_episode`、`action_next_episode`)。
3. **Compose** 里用 `stringResource(R.string.xxx)`(带参数用 `%1$s` / `%1$d` 占位);**Activity / 适配器**里用 `getString(R.string.xxx, args)`。
4. **不要**把拼接出来的句子拆成多段文案(语序会随语言变化);需要拼接时整体做一条带占位符的词条。
5. 注释与日志里的中文**不算**硬编码,守卫测试会跳过 `//` 与 `/* */`。

## 降基线的正确做法

迁移一个文件的文案后:

1. 把该文件里的中文字面量改成 `stringResource(...)` / `getString(...)`;
2. 在 `values/strings.xml` 与 `values-en/strings.xml` 补齐词条;
3. 按下面的命令重算,把 `i18n-baseline.txt` 里对应行调小(或删除),并更新文件头部注释里的合计数字;
4. 跑 `:app:testDebugUnitTest` —— `I18nGuardTest` 会挡住「改了代码却忘了调基线」以外的所有回退。

```bash
cd android && ./gradlew.bat --no-daemon :app:testDebugUnitTest --tests 'com.linnaspro.app.architecture.I18nGuardTest'
```

基线只校验「不得比记录的更多」,所以忘记调小不会误报;但为了能看到真实进度,迁移后请同步调小。

## 分期计划

| 期 | 范围 | 预估文案量 |
|---|---|---|
| i18n-1 ✅(1.8.82) | 资源基建 + 守卫 + 播放器外壳 / 回收站 / 文件行徽标 | 17 处 |
| i18n-2 ✅(1.8.83) | 播放器弹层(`PlayerSheets.kt`,含「更多 / 倍速 / 字幕 / 选集 / 播放设置」)+ 设置四页(`ui/settings/*`) | 114 处;列表型文案改为资源 ID(`seekStepLabels()` / `gestureSensLabels()` / `subtitleScaleLabels()` / `sleepCustomLabel(custom, …)`),设置行清单改 `List<Int>`,7 个单测同步 |
| i18n-3 ✅(1.8.84) | 文件页顶部区(`FilesHeader.kt`)+ 纯函数文案(`sortLabel`、`crumbPairs`、`rowMetaKind`、`trashHintText`、`detailToggleRes`、`episodeHeaderRes`、`DETAIL_META_RES`) | 37 处;纯函数改为返回 `@StringRes Int` 或接受 `Resources`,`rowMeta` 拆成语义类型 `RowMeta` + Compose 侧拼装,5 个单测同步 |
| i18n-4a ✅(1.8.85) | 保险箱(`VaultActivity` + `VaultScreen`)与图片查看(`ImageActivity`) | 197 处;Activity 用 `getString(...)`、带参文案改位置化格式串,新增 168 条词条 |
| i18n-4b | 8 个管理页(`Alerts`/`Audit`/`Devices`/`LibraryAdmin`/`Maintenance`/`Storage`/`UserAdmin`/`VersionCheck`)+ 存储页 | 约 400 处 |
| i18n-4c | `FileTabController` / `SettingsTabController` / `TransferTabController` / `MainActivity` / `SpaceActivity` / `CollectionsActivity` / `SharesActivity` 等 + XML 布局 `android:text` | 约 700 处 + 47 处(布局) |
| i18n-5 | 日期/大小/时长按语言格式化(`String.format(Locale.US, ...)` 的本地化)、复数字符串(`plurals`)、App 内语言切换(可作为 `AppCompatDelegate.setApplicationLocales` 入口)、伪语言(pseudo-locale)回归 | — |

> 说明:Kotlin 侧剩余文案主要集中在 `LinNasProClient` 之外的界面层;`Client*.kt` / `Prefs.kt` 里的中文多为异常消息与键名,**不进入翻译范围**(服务端返回的是中文技术信息),`ApiTypes.kt` 等异常文案按需处理。

## 与其它文档的关系

- 文案风格与配色等设计约定见 [DESIGN.md](../DESIGN.md);
- Android 现代化整体路线(Compose 迁移、工程化)见 [ANDROID_MODERNIZATION_PLAN.md](ANDROID_MODERNIZATION_PLAN.md);
- 当前版本与最近改动见 [DEVELOPMENT_STATUS.md](DEVELOPMENT_STATUS.md) 与 [CHANGELOG.md](../CHANGELOG.md)。
