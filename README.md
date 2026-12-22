<div align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.png" width="128" height="128" alt="StarSign Logo" />
  <h1>StarSign</h1>
  <p>面向个人学习与架构研究重构的 Android 客户端（Kotlin / Jetpack Compose / Material 3）</p>
</div>

> [!CAUTION]
> **仅供技术学习与架构研究，严禁违规与商业用途。**  
> 本项目仅用于个人学习与技术交流（包括但不限于 Android 现代客户端架构重构、Kotlin/Compose 工程实践、网络通信机制与协议分析）。任何个人或组织**严禁**将本项目代码及其衍生品用于商业用途、有偿服务、换皮二次分发，或任何违反法律法规、平台服务协议及校纪校规的行为。

> [!IMPORTANT]
> **免责声明**
> 1. **使用风险自负**：任何个人或组织因下载、编译、修改、运行、传播或以其他方式使用本项目所导致的任何直接或间接后果——包括但不限于账号受限/封禁、数据异常、违纪处分、经济损失或法律纠纷——均由使用者**自行承担全部责任**，项目作者及贡献者概不负责，亦不承担任何连带责任。
> 2. **禁止滥用与规避监管**：本项目**不鼓励、不支持、亦不背书**任何形式的考勤造假、代签牟利、批量恶意请求或规避正常教学管理与身份核验的行为。请务必在合法合规、且符合所在机构管理规定的前提下仅作代码阅读与技术研究使用。
> 3. **不提供任何担保**：本项目按“现状（AS IS）”提供，不附带任何明示或暗示的可用性、稳定性、安全性或适用性担保。
> 4. **退出条款**：若您不同意上述全部条款，请立即关闭本页面，停止下载、编译或使用本项目，并删除本地已留存的相关代码及产物。

> [!NOTE]
> **隐私与合规通知**
> - 本项目致力于保持代码纯净，不主动收集、存储或向第三方上报任何用户个人身份信息（PII）及遥测数据。
> - 本项目与任何学校、教育机构或第三方软件厂商均无隶属、合作或授权关系，文中提及的相关项目或产品名称仅作技术说明与背景引用。
> - 如本仓库内容在无意间侵犯了您的合法权益或存在不当之处，请通过 GitHub Issue 联系说明，核实后将第一时间配合整改或移除相关内容。

---

## 项目简介

**StarSign** 是基于开源项目 [ChaoxingSignFaker](https://github.com/aquamarine5/ChaoxingSignFaker) 独立分支并持续重构演进的 Android 客户端。

### 为什么重构

原项目在长期功能迭代过程中逐渐积累了较多外部服务依赖与高耦合模块，维护、排障和扩展的成本持续增加。`StarSign` 致力于剥离与核心能力无关的上游服务与遥测依赖，建立独立、纯净、清晰可维护的构建与代码体系。

### 当前进展

- **独立身份与共存隔离**：包名切换为 `io.starsign.app`，隔离 Provider `authorities`、自定义权限、Intent Action 与 `starsign://import` Deep Link，可与原版共存安装；日志导出目录统一至 `Download/StarSign/`。
- **纯净隐私去耦**：已彻底剥离原上游 Sentry、友盟（UMeng）、Stackbricks、Supabase 排行榜与远程黑名单，统计卡片改为纯本地 Proto DataStore 存储。
- **独立版本与更新体系**：通过 `version.properties` 单点管理版本（当前 `v0.1.0`），支持基于 Cloudflare R2 静态清单的应用内自动更新与 SHA-256 校验。
- **星空金紫视觉包装**：配套自适应与 Android 13+ Monochrome 单色主题图标、Android 12+ 原生 SplashScreen 星空金紫启动屏，以及支持浅/深色模式的 StarSign 星空金紫 Material 3 主题（Android 12+ 可在设置页按需切换系统动态取色）。

---

## 本地构建说明

### 环境要求

- **JDK**：Java 21（推荐 Temurin 21）
- **Android SDK**：`compileSdk = 37`，`minSdk = 26`，目标 ABI `arm64-v8a`
- **IDE**（可选）：Android Studio（支持 AGP 9.4 / Kotlin 2.4）

### 配置 `local.properties`

在仓库根目录复制示例文件为 `local.properties`（已被 `.gitignore` 忽略，切勿提交到版本库）：

```bash
cp local.properties.example local.properties
```

按本机环境填写配置项（亦可通过对应环境变量注入，便于 CI 构建）：

| `local.properties` 键 | 对应环境变量 | 必填性 | 说明 |
| --- | --- | --- | --- |
| `sdk.dir` | `ANDROID_HOME` | 本地构建必填 | Android SDK 路径（Android Studio 会自动写入） |
| `signing.storeFile` | `SIGNING_STORE_FILE` | 正式签名包必填 | 自有 `.jks` 签名证书路径（留空则 Debug 包使用默认调试签名） |
| `signing.storePassword` | `SIGNING_STORE_PASSWORD` | 正式签名包必填 | Keystore 密码 |
| `signing.keyAlias` | `SIGNING_KEY_ALIAS` | 正式签名包必填 | 签名别名 |
| `signing.keyPassword` | `SIGNING_KEY_PASSWORD` | 正式签名包必填 | Key 密码 |
| `baidu.apiKey` | `BAIDU_API_KEY` | 地图/定位功能必填 | 百度地图 Android SDK AK（需绑定 `io.starsign.app` 与当前证书 SHA1） |
| `update.baseUrl` | `UPDATE_BASE_URL` | 可选 | Cloudflare R2 自动更新基础 URL（不带末尾斜杠，留空则禁用应用内更新检查） |

### 编译与打包命令

**Windows（PowerShell）：**

```powershell
# 仅校验 Kotlin 编译
.\gradlew.bat :app:compileDebugKotlin

# 构建 Debug APK
.\gradlew.bat :app:assembleDebug

# 构建正式签名混淆 Release APK（需先配置 signing.*）
.\gradlew.bat :app:assembleRelease
```

**macOS / Linux：**

```bash
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease
```

编译产物位于 `app/build/outputs/apk/<buildType>/`，默认按 `version.properties` 命名为：

- Debug：`StarSign-v<version>-arm64-v8a-debug.apk`
- Release：`StarSign-v<version>-arm64-v8a-release.apk`

### GitHub Actions 自动化工作流

- **日常 CI 与预览出包**（[`.github/workflows/build.yml`](./.github/workflows/build.yml)）：在推送 `main` 或发起 PR 时自动执行无私密密钥的 Debug 编译并上传预览 APK 与 SHA-256 到 Actions Artifacts（支持手动触发）。
- **正式发版流水线**（[`.github/workflows/release-r2.yml`](./.github/workflows/release-r2.yml)）：推送与 `version.properties` 一致的 `v*` Tag（或手动触发）后，自动构建签名 Release APK，生成 `stable.json` 并发布至 Cloudflare R2 更新源与 GitHub Release（内置 `dry_run` 演练模式）。

---

## 致谢与开源协议

- **特别致谢**：本项目基于开源项目 [ChaoxingSignFaker](https://github.com/aquamarine5/ChaoxingSignFaker)（作者 `@aquamarine5` / Brainspark）进行重构与演进，衷心感谢原作者在协议研究与基础框架实现上的开源贡献。
- **开源协议**：本项目沿用 **GNU Affero General Public License v3.0 ([AGPL-3.0](./LICENSE))** 许可证开源发布。
  - 复用原项目（`@aquamarine5`）的代码均保留原有版权与许可声明，并标注重构与修改说明。
  - 任何基于本项目的修改、衍生或再分发，均须遵守 [AGPL-3.0](./LICENSE) 协议条款（公开对应完整源代码并保留许可证文本）。
