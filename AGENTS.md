# 项目开发规范

## 项目概览与分支约定
- 技术栈：Android（Kotlin / Java 21），Jetpack Compose + Material 3，OkHttp，Proto DataStore（`app/src/main/proto/datastore.proto`，通过 `context.chaoxingDataStore` 访问）；JSON 按所在文件既有风格使用 `fastjson2` 或 `kotlinx.serialization`，重构前避免无故混用或引入冗余框架。
- 核心源码目录：`app/src/main/java/io/starsign/app/`（`api/`、`signer/`、`data/`、`feature/`、`navigation/`、`shell/`、`screen/`、`components/`、`entity/`、`ui/`、`update/`、`utilities/`）。
- 本仓库（StarSign）为独立重构项目，默认主分支为 `main`，不再对齐上游；日常重构可在 `main` 或新建特性/重构分支上进行（向远端执行 `git push` 或涉及主分支的合并/变基操作须经用户明确允许后再执行）。
- 根目录下的 `ref/` 目录是原上游仓库的本地只读参考副本（已在 `.gitignore` 中忽略）。开发和搜索代码时务必排除 `ref/`，不要与当前项目混淆，也不要修改其中的文件；参考其中实现时，严禁重新引入已移除的 PII 遥测上报、赞助弹窗或覆盖自定义签名配置。
- 代码阅读：在目前阶段，尽量避免全量读取文件，因为现有单文件普遍较大，优先搜索定位后按行范围分段读取，避免造成过重的上下文负担。

## Kotlin 编码与重构规范
- 异常捕获使用 `runCatching`，不使用 `try-catch`（资源释放优先用 `.use {}`，清理/复位状态允许 `try-finally`）。
- 在协程 / `suspend` 函数中使用 `runCatching` 时，必须保证 `CancellationException` 继续向上传播（例如 `.onFailure { if (it is CancellationException) throw it }`）；UI 错误提示优先复用 `utilities/ChaoxingResponseHelper.kt` 中的 `toastReport` / `snackbarReport`（内部已处理取消异常与可预期异常）。
- 业务与运行时校验使用 `checkPredictable` 和 `requirePredictable`，不使用 Kotlin 标准库的 `check` 和 `require`。两者位于 `utilities/ChaoxingResponseHelper.kt`，检查失败时抛出 `ChaoxingPredictableException`。
- 不要使用 `SharedPreferences`；本地持久化统一使用 Proto DataStore（`datastore.proto` + `context.chaoxingDataStore`）。
- 局部与状态布尔变量优先以 `is` 开头（`has`/`can`/`should` 视语义而定；Protobuf 与网络 JSON 字段名以实际 schema/接口为准）。
- 适时编写简洁清晰的中文注释：说明模块职责、关键流程、反风控/协议约束及“为什么这样写”，提升可读性与可维护性；避免复述字面逻辑的冗余注释。
- 面向独立重构：在保证功能可用的前提下，优先改善代码结构、拆解高耦合大文件、提升可维护性，无需为兼容上游代码风格而妥协。

## 构建、验证与 Git
- 现有 `ExampleUnitTest` 与 `androidTest` 为空模板，请勿运行空测试任务；修改代码后使用 `.\gradlew.bat :app:compileDebugKotlin`（或 `.\gradlew.bat assembleDebug`）验证编译。后续如为重构后的纯逻辑模块新增了有效单元测试，可针对性运行对应测试类。
- 构建输出的重定向日志与临时文件统一放到项目根目录的 `.temp/` 目录下（已在 `.gitignore` 中忽略，例如 `.temp/build.log`），不要写入系统 C 盘 `%TEMP%`，也不要散落在项目根目录；无需更改 `buildDir`。
- 使用 Git 进行版本管理（半自动模式）：代码改动经编译验证通过后，可按需在本地 `git commit`；提交前必须检查 `git status` 和 `git diff`，仅暂存本次相关改动，严禁使用 `git add -A` 误提交未跟踪的抓包、日志或临时文件。分支合并统一使用合并提交（`git merge --no-ff`），不使用 fast-forward，以保留清晰的分支合入历史；`git push` 及涉及主分支的合并/变基操作必须经用户明确确认后执行。
