# StarSign 外包装与品牌去耦 TODO

> 说明：本清单**仅涵盖非核心业务逻辑的“外包装”事项**（品牌信息、图标/视觉、第三方服务/Key、构建与发版包装、界面可见文案与外部链接），与 [`TODO.md`](./TODO.md)（批量代签风控与底层协议修复）相互独立；暂不涉及核心代码架构拆包与目录骨架重构。本清单已完成并归档。

## 已完成项
- [x] 工程名改为 `StarSign`（`settings.gradle` `rootProject.name`）
- [x] 桌面显示名改为 `💰ZXD`（`app/src/main/res/values/strings.xml` `app_name`）
- [x] 替换应用图标，补全 Android 自适应图标（`mipmap-anydpi-v26/ic_launcher*.xml` + 五档分辨率 `ic_launcher` / `ic_launcher_round` / `ic_launcher_background` / `ic_launcher_foreground`）
- [x] 应用包名 `applicationId` 切换为 `io.starsign.app`（`app/build.gradle`）
- [x] 隔离 Manifest 权限、`coursesProvider` 的 `authorities` 与外部 Intent Action（`${applicationId}.*` + `BuildConfig.APPLICATION_ID`），支持与原版共存安装
- [x] 移除 `MainActivity.kt` 与 `ImportOtherUserActivity.kt` 中上游残留的改名/改包名强退校验

---

## 总览与推荐顺序

| 优先级 | 分组 | 核心目标 |
| --- | --- | --- |
| **P0（最优先）** | 外部 SDK 密钥与上游后台剥离 | 解决百度地图鉴权失效、防止向原上游后台/更新源发请求或误装原版 APK |
| **P1（高）** | 版本号、签名配置与发版产物包装 | 建立 StarSign 独立版本号、自有签名配置与规范 APK 产物命名 |
| **P2（中）** | App 内可见品牌文案、链接与导出目录 | 清理所有用户可见的「随地大小签 / ChaoxingSignFaker / @aquamarine5」痕迹 |
| **P3（低 / 体验增强）** | 视觉包装与仓库工程化 | 主题名/启动屏/Monochrome 图标、无用资源瘦身、GitHub Actions 构建流 |

---

## 1. [P0] 外部 SDK Key 替换与上游第三方服务剥离

> 这一组最影响**实际安装运行体验与隐私纯净度**（与 `AGENTS.md` 中“不向上游上报 PII/遥测”一致）。

### 1.1 百度地图 SDK Key 重新绑定（影响定位与地图选点）
- **现状**：原 `app/src/main/AndroidManifest.xml` 硬编码的 AK 已改为通过 `local.properties`（`baidu.apiKey` / 环境变量 `BAIDU_API_KEY`）经 `manifestPlaceholders` 注入，且已在百度地图控制台绑定 `io.starsign.app` 与当前签名 SHA1。
- **涉及文件**：`app/src/main/AndroidManifest.xml`、`app/build.gradle`、`local.properties`（已忽略）
- [x] 在百度地图开放平台为 `io.starsign.app` + 自有签名 SHA1 绑定 Android AK。
- [x] 将 AK 改为从 `local.properties` / 环境变量读取并通过 `manifestPlaceholders` 注入 `AndroidManifest.xml`。

### 1.2 剥离上游自动更新源（Stackbricks）与上游域名白名单
- **现状**：已下线 Stackbricks 自动更新服务、Gradle 插件与七牛/Cloudflare 发布配置，移除了 `settings.gradle` 中的上游 GitHub Packages 凭证配置（`GHP_TOKEN`），移除了启动/登录/设置页的更新检查与弹窗，并清理了 `network_security_config.xml` 中对 `aquamarine5.*` 的明文 HTTP 放行规则（后续如需自动更新，可在 P1 确定版本与发版规范后再接入 `PoseidonLi0514/StarSign` 的 GitHub Releases）。
- [x] 下线或替换为自有更新机制（已先移除 Stackbricks 更新源与启动检查更新弹窗）。
- [x] 清理 `app/build.gradle` 中的 `stackbricksConfig`（含原上游 changelog）及 `settings.gradle` 中不再需要的上游仓库凭证配置。
- [x] 清理 `app/src/main/res/xml/network_security_config.xml` 中的 `aquamarine5.*` 明文域名规则。

### 1.3 清理原上游遥测、崩溃上报、排行榜与远程黑名单
- **现状**：
  - **Sentry**：已移除 `app/build.gradle` 的 `io.sentry.android.gradle` 插件与 `sentry` 块、`AndroidManifest.xml` 中全部 `io.sentry.*` 配置与 `MainActivity.kt` 的 `SentryAndroid.init`，并将 `Throwable.sentryReport()` 替换为纯本地 Logcat 记录的 `Throwable.logUnexpectedError()`（保留协程 `CancellationException` 传播）。
  - **友盟（UMeng）**：已移除 `com.umeng.umsdk:common` / `asms` 依赖、`BuildConfig.umengChannel`、`AndroidManifest.xml` 的 `um.*` intent-filter、所有 `UMengHelper` / `MobclickAgent` / `UMConfigure.getOaid` 调用（主账号设备码沿用既有持久化虚拟 OAID 加密回退机制），并将 `ChaoxingSigner` 复用的纯 `md5` 迁移至 `utilities/HashHelper.kt`。
  - **上游 Supabase 排行榜**：已移除 `ChaoxingAnalyser` 对上游 Supabase 的全部读写与排行榜实体类，将 `AnalyserCard` 精简为纯本地签到次数统计卡片（数据仅读写本地 Proto DataStore）。
  - **上游远程封禁名单**：已移除 `BlockedContent` 及其对 `cdn.aquamarine5.fun/chaoxingsignfaker_banlist.json` 的远程拉取，并清理了设置页已失效的 `BypassBlockedChecking` / `setRankCount` 隐藏命令。
- [x] 移除或禁用原上游 Sentry DSN 与 Gradle 插件配置（改为仅本地日志记录）。
- [x] 移除友盟 SDK 依赖、`UMengHelper` 上报调用及 `AndroidManifest.xml` 中的 `um.*` intent-filter（已将纯 `md5` 工具方法迁移至 `utilities/HashHelper.kt`）。
- [x] 剥离 `ChaoxingAnalyser` 对上游 Supabase 的读写及设置页 `AnalyserCard`（已改为纯本地签到统计卡片）。
- [x] 移除 `BlockedContent` 对 `cdn.aquamarine5.fun/chaoxingsignfaker_banlist.json` 的远程拉取。

---

## 2. [P1] 版本号、签名体系、发版打包与 Cloudflare R2 自动更新

- **现状**：
  - 已新增 `version.properties` 单点管理独立版本号，当前为 `0.1.0`（`versionCode = 10099`，公式 `MAJOR * 1_000_000 + MINOR * 10_000 + PATCH * 100 + STAGE`，`STAGE = 99` 为正式版）。
  - `app/build.gradle` 已清理上游默认签名回退路径 `../jks/my-release.jks` / `myrelease`，改为仅使用 `local.properties` 或环境变量注入的自有签名配置，并设置 `base.archivesName = "StarSign-v${appVersionName}-arm64-v8a"` 与 `BuildConfig.UPDATE_BASE_URL`。
  - 已接入基于 Cloudflare R2 静态清单的应用内自动更新（`update/AppUpdateManifest.kt`、`update/AppUpdateManager.kt`、`components/AppUpdateDialog.kt`），支持冷启动静默检查、设置页手动检查与开关、SHA-256 校验、FileProvider 拉起安装及浏览器兜底下载。
  - 已配置 `.github/workflows/release-r2.yml`，支持推 `v*` Tag 或手动触发自动编译签名 Release APK 并发布至 R2 独立子目录（默认前缀 `starsign/`，隔离同桶其他服务）。
- [x] 重置独立版本体系（`version.properties`：`0.1.0` / `versionCode = 10099`，并确立后续递增规则）。
- [x] 整理 StarSign 自有签名配置（清理上游默认回退路径、通过 `local.properties` / 环境变量注入，并验证 `assembleRelease` 混淆与签名打包通过）。
- [x] 配置规范的输出 APK 命名（`StarSign-v0.1.0-arm64-v8a-debug.apk` / `StarSign-v0.1.0-arm64-v8a-release.apk`）。
- [x] 补充 `local.properties.example`（列出 `sdk.dir`、签名参数、百度地图 AK 与 `update.baseUrl`）。
- [x] 接入 Cloudflare R2 自动更新客户端与 GitHub Actions 发版流水线（`.github/workflows/release-r2.yml`）。

---

## 3. [P2] App 内可见品牌文案、链接与文件导出目录

- **现状**：已完成 P2 全部项：App 内可见品牌文案替换为 `StarSign`、移除原联系/反馈邮箱入口、设置页 GitHub 链接与底部版本栏更新为 StarSign / `developed by Marvin Lee.`、代签分享链接切换为零部署自定义 Scheme `starsign://import`（应用内扫码与粘贴仍兼容旧链接），以及调试日志导出目录改为 `Download/StarSign/`。

### 3.1 关键入口页与关于/设置页品牌替换
- [x] **首次启动欢迎/免责页**（`app/src/main/java/.../screen/WelcomeScreen.kt`）：
  - 已将标题与正文中的「随地大小签（ChaoxingSignFaker）」替换为 `StarSign`；
  - 已将开源协议说明与实际仓库的 `AGPL-3.0` 对齐，保留原上游 `ChaoxingSignFaker（@aquamarine5）` 归属声明，并同步更正为不主动收集或上报统计与遥测信息；
  - 第三方信息共享清单仅保留百度地图 SDK。
- [x] **登录页**（`app/src/main/java/.../screen/LoginScreen.kt`）：
  - 已替换顶部标题为 `StarSign`、移除反馈邮箱按钮及旧邮箱引用，并更新底部版本信息文案为 `StarSign`。
- [x] **设置页**（`app/src/main/java/.../screen/SettingScreen.kt`）：
  - GitHub 按钮链接已改为 `https://github.com/PoseidonLi0514/StarSign`（文案同步更新）；
  - 已移除联系作者邮件按钮（连同登录页移除后一并清理未引用的 `res/drawable/ic_mail.xml`）；
  - 底部版权/版本栏已改为 `StarSign <versionName> (<versionCode>), buildDate: <date>, developed by Marvin Lee.`。

### 3.2 提示文案、分享链接与导出目录统一
- [x] 替换其余界面中的「随地大小签 / ChaoxingSignFaker」提示文案：
  - `MainActivity.kt`（`请先登录 StarSign`）
  - `ChaoxingExternalCourseProvider.kt`（`请先打开 StarSign 登录学习通`）
  - `screen/OtherUserScreen.kt`（设备码说明、更新提示、二维码提示、分享文本中的品牌名及人脸照片说明弹窗）
  - `screen/PasswordSignScreen.kt`、`screen/QRCodeSignScreen.kt`
  - `components/CommonCardTip.kt`（已移除旧邮箱与反馈引导）、`components/FaceRecognitionNewFeatureTips.kt`、`components/OtherUserSelectorComponent.kt`
- [x] 切换代签分享链接与 Deep Link Scheme（零部署方案）：
  - `app/src/main/AndroidManifest.xml` 已将 `ImportOtherUserActivity` 的 scheme 改为 `starsign://import`（避免与原版共存时抢占 `cxsignfaker://import`）；
  - `api/ChaoxingOtherUserHelper.kt` 已改为生成 `starsign://import?phone=...`，去掉上游域名 `http://cdn.aquamarine5.fun/`；
  - `entity/ChaoxingOtherUserSharedEntity.kt` 抽出统一 `parseFromShareText` / `parseFromShareUrl` 解析器（回退读取二维码 `rawValue` 并改用 `Uri.parse`），`screen/OtherUserScreen.kt` 粘贴导入复用该解析器并同步更新分享文本（应用内扫码与粘贴仍兼容 `starsign://`、`cxsignfaker://` 与 `http(s)://` 旧链接）。
- [x] 日志导出目录改名：
  - `utilities/SignRouteDebugLogger.kt` 与 `utilities/UaHeaderDebugLogger.kt` 的 `EXPORT_SUB_DIR` 已从 `"ChaoxingSignFaker"` 改为 `"StarSign"`（导出至 `Download/StarSign/`），并同步更新日志头部标题。

---

## 4. [P3] 视觉包装细节、无用资源瘦身与仓库工程化

### 4.1 图标与启动/主题视觉包装
- [x] **Android 13+ Monochrome 单色主题图标**：新增 `res/drawable/ic_launcher_monochrome.xml`（八瓣星徽 + 倾斜星轨 + 四芒星矢量），并在 `mipmap-anydpi-v26/ic_launcher*.xml` 补充 `<monochrome>` 层适配桌面主题取色。
- [x] **XML 主题名与冷启动页**：将 `res/values/themes.xml` 及 `AndroidManifest.xml` 中的 `Theme.ChaoxingSignFaker` 改为 `Theme.StarSign`，新增 `Theme.StarSign.Splash`、`res/values-night/themes.xml`、`res/values-v31/themes.xml`、`res/drawable/ic_splash_starlight.xml` 与 `res/drawable/bg_launch_splash.xml`（深紫星空底 `#1C1836` + 鎏金星徽），并在 `MainActivity.onCreate()` 启动后平滑切换回常规主题，兼容 Android 8–11 与 Android 12+ 原生 `SplashScreen`。
- [x] **应用默认配色与主题美化**：重构 `ui/theme/Color.kt`、`ui/theme/Theme.kt`（更名为 `StarSignTheme`）与 `res/values/colors.xml`，定制贴合 StarSign 星空金紫风格的完整 Material 3 浅/深色配色与设置页统一星空色板（`LocalStarSignCardPalette`），修复原有 `onPrimary` 与深色卡片对比度问题，同时在 `datastore.proto` 与设置页新增 Android 12+「跟随系统动态取色」开关（默认展示 StarSign 星空金紫主题，按需一键切换系统 Dynamic Color），并补全 `ImportOtherUserActivity` 主题包裹与 Edge-to-Edge。

### 4.2 清理已弃用的上游视觉/静态资源
- [x] 清理未再挂载的赞助组件与静态图（已确认 UI 无调用，随 P0 清理上游域名与友盟引用一并删除）：
  - `app/src/main/res/raw/img_sponsor.jpg`（约 114 KB）
  - `components/SponsorCard.kt`、`components/SponsorAlertDialog.kt`、`components/SponsorPopupDialog.kt`
- [x] 随第 1 节移除友盟/Sentry/Stackbricks/黑名单/排行榜，已同步清理未被引用的 `res/drawable/ic_umeng.xml`、`res/drawable/ic_sentry.xml`、`ic_user_lock.xml`、`ic_chart_line.xml`、`ic_circle_arrow_up.xml`、`ic_arrow_big_up_dash.xml`。

### 4.3 仓库外包装与自动化（可选）
- [x] 整理根目录历史参考文档（`captured_sign_fields.md`、`qrcode_location_sign_capture.md`、`UNFIXED_SIGN_RISKS.md`、`UPSTREAM_1_21_SIGNING_DIFF.md`），已归档至 `docs/` 目录（均保持本地忽略，未纳入 Git 追踪）并同步更新 `.git/info/exclude` 与 `TODO.md` 中的路径引用。
- [x] 更新 `README.md`：补充 StarSign 图标展示、当前重构进展、本地构建与 `local.properties` 配置说明、GitHub Actions 流水线说明及致谢原项目说明。
- [x] 补充 `.github/workflows/build.yml`：Push/PR 到 `main`（忽略纯文档改动）及手动触发时自动执行无私密密钥的 Debug APK 编译与 SHA-256 校验，上传 Actions Artifacts 并输出构建摘要。
