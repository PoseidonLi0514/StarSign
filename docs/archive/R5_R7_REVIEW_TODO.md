# R5–R7 重构复核修复 TODO

> 复核范围：`refactor/r5-r7-layering-sign-cleanup`，基线 `main` @ `1e83759`。R5：`4b69934`；R6.2–R6.3：`1f957a3`；R6.1：`1ba12fb`；R7：`f01c129`。下文源码路径相对历史目录 `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/`（后已迁至 `app/src/main/java/io/starsign/app/`）。
>
> 本清单追踪 R5–R7 重构新引入或放大的问题。基线既有缺陷已统一补记于 [KNOWN_BUGS.md](../KNOWN_BUGS.md) 第三节；**人脸识别模块相关问题（含本轮复核发现项与基线项）因后续可能弃用该功能，已统一单独归档于 [KNOWN_BUGS.md](../KNOWN_BUGS.md) 第四节，暂不修复**。不改动主计划 [TODO.md](./TODO.md)。

**结论：已完成除人脸识别外全部新引入/放大问题（#1–#7、#9–#12）的源码修复与回归单测补充；#8（人脸识别拍照覆盖层 `BackHandler` 遮蔽）按规划单独归档至 `KNOWN_BUGS.md` 第四节暂不修复。** R5–R7 在消除底层对 UI 反向依赖（0）、收口 UI 直写 DataStore（0）、拆分超千行文件（0）及保持反风控/静态机型表等价性方面达标；本轮补修聚焦于相机/扫码退场动画重叠销毁、告警事件流缓冲、定位按钮回退逻辑、弹窗/页面销毁前落盘以及若干边界状态收尾。

## 优先级总览

| 编号 | 优先级 | 阶段 | 问题 | 状态 |
| --- | --- | --- | --- | --- |
| 1 | **P0** | R6.3 | `QRCodeScanComponent` / `CameraComponent` 在 `onDispose` 调全局 `provider?.unbindAll()`，退场动画重叠期误杀新相机 | 已修（待设备回归） |
| 2 | **P1** | R5 | `ChaoxingHttpClient.warningMessages` 用 `replay=0` 的 `MutableSharedFlow`，无订阅者时静默丢弃告警 | 已修 + 单测 |
| 3 | **P1** | R6.2 | `GetLocationComponent` 有历史记忆位置且未点地图时，点击“定位”FAB 强制跳回记忆位置 | 已修（待设备回归） |
| 4 | **P1** | R6.1 | `QRCodeSignScanOverlay` 漏退场守卫且取消/重试击穿遗留第 3 分支，致重复签到或按钮锁死 | 已修（待设备回归） |
| 5 | **P1** | R6.2 / R7 | `WelcomeScreen` 与 `SaveFavoriteLocationDialog` 启动 IO 写入后立即销毁页面/弹窗导致写入被取消 | 已修（待设备回归） |
| 6 | **P1** | R6.3 | `CameraComponent` 异步图库解码、失败/取消/超量选图及未交付退出存在大尺寸 `Bitmap` 泄漏 | 已修（待设备回归） |
| 7 | **P2** | R6.1 | `PhotoSignSubViews` 丢失 `isSignForOther` 守卫，`Crossfade` 退场期间吞掉返回键 | 已修（待设备回归） |
| 8 | ~~P2~~ | R6.1 | `SignFaceCaptureOverlay` 外层 `BackHandler(isVisible)` 被内层 `FaceRecognitionComponent` 遮蔽 | **暂不修（人脸识别单独归档，见 `KNOWN_BUGS.md` F2）** |
| 9 | **P2** | R5 | `CourseListScreen` 处理 `SessionExpired` 返回 `emptyList()` 而非 `null`，退场期间误清状态并发多余请求 | 已修 |
| 10 | **P2** | R6.2 | `LocationRepository` / 收藏弹窗同坐标覆盖、删除语义不一致，且 `updateData` 内布尔标记未重置 | 已修 + 单测 |
| 11 | **P2** | R5 | `OtherUserSelectorComponent` 加载完成前未禁用签到按钮，点击后状态被 `initializeStatuses` 覆写 | 已修 + 单测 |
| 12 | **P3** | R5 / R6.1 / R7 | `AppClientConfig` 并发回写、`SignActivityStageScaffold` 重试连点、`SignExecutionEffectHost` key、`storedValue` 可见性、`GroupListScreen` 星标并发 | 已修 + 单测 |

## 详细任务清单

### 1. [P0] `QRCodeScanComponent` / `CameraComponent` 在 `onDispose` 调用全局 `provider?.unbindAll()`

- **位置**：`components/QRCodeScanComponent.kt:250-262`、`components/CameraComponent.kt:206-213`。
- **原因**：R6.3 在 `QRCodeScanComponent.onDispose` 新增了进程级 `provider?.unbindAll()`，`CameraComponent.onDispose` 亦沿用全局 `unbindAll()`。当两个相机/扫码覆盖层存在 400ms 退场与入场动画重叠时（如拍照/扫码连续切换、人脸拍照转扫码等），旧组件退场结束执行的 `unbindAll()` 会直接解绑新挂载相机的 `Preview` 与 `ImageAnalysis`，导致画面黑屏/定格无法使用。
- [x] `QRCodeScanComponent.onDispose` 删除 `provider?.unbindAll()`（仅通过 `controller.clearImageAnalysisAnalyzer()` + `controller.unbind()` 解绑自身用例）；`CameraComponent.onDispose` 改为仅解绑自身用例 `provider?.unbind(preview, imageCapture)`。
- [ ] **验收**：待设备回归验证扫码/拍照连续切换与快速重开场景预览正常、无黑屏定格。

### 2. [P1] `ChaoxingHttpClient.warningMessages` 无订阅者时静默丢弃告警

- **位置**：`api/ChaoxingHttpClient.kt:168-169, 395-397`、`ImportOtherUserActivity.kt:58-70`、`shell/StarSignApp.kt:112-116`。
- **原因**：R5 将告警 Toast 抽为 `MutableSharedFlow<String>(extraBufferCapacity = 4)`（`replay = 0`）且仅在 `StarSignApp` 收集。`SharedFlow` 在无活跃订阅者时不缓冲，`tryEmit` 直接丢弃事件；外部链接冷启动 `ImportOtherUserActivity` 或主界面配置变更重建空窗期均会丢提示。
- [x] 将 `_warningMessages` 改为 `Channel<String>(capacity = Channel.BUFFERED)` + `receiveAsFlow()`，并在 `ImportOtherUserActivity` 同步收集展示 Toast（同步补齐导入失败分支 `CancellationException` 传播）。
- [x] **验收**：`ChaoxingClientConfigTest.warningMessagesBufferWhenNoCollectorIsAttached` 验证无订阅者时发送可可靠缓冲并被后续订阅者消费。

### 3. [P1] `GetLocationComponent` 存在历史记忆位置时点击“定位”FAB 反跳回记忆位置

- **位置**：`components/GetLocationComponent.kt:141-190, 482-490`。
- **原因**：R6.2 通过 `BaiduMapSession.requestCurrentLocation()` 修复了定位重启后，用户若存在历史签到记忆位置且尚未点选地图（`!session.hasSelectedMarker`），点击“定位”FAB 触发 `onLocationReceived` 会再次落入初始记忆位置分支，把地图和选点强行拉回历史地点。
- [x] 引入 `hasAppliedInitialLocation` 与 `isUserLocationRequested` 区分首次自动定位与用户主动点击“定位”按钮，用户主动点击一律平滑移向真实 GPS 坐标；同步消除 `targetCenter` 中的 `latitude!!`/`longitude!!` 非空断言。
- [ ] **验收**：待设备回归验证有签到历史时初次进入展示记忆位置、点击“定位”FAB 准确回到当前 GPS 位置。

### 4. [P1] `QRCodeSignScanOverlay` 漏加退场动画守卫，单人重试/取消扫码击穿遗留第 3 分支

- **位置**：`feature/sign/qrcode/QRCodeSignScanOverlay.kt:67-105`、`screen/QRCodeSignScreen.kt:315-322, 533-605`。
- **原因**：R6.1 抽离 `QRCodeSignScanOverlay` 时未同步 R4 `CourseQRCodeScanOverlay` 的退场可见性/暂停守卫；单人重试消费 `getQRCodeContinuation` 后未置 `isQRCodeScanPause.value = true`，且取消扫码 `closeQRScanning()` 非连续分支将 `isQRCodeScanPause.value` 设为 `false`，400ms 退场内相机/相册回调直接落入第 605–665 行遗留第 3 分支，触发重复并发签到或在解析失败时将 `isSigning` 永久锁死。
- [x] 在 `QRCodeSignScanOverlay` 补齐 `rememberUpdatedState(isVisible)`、`LaunchedEffect(isVisible) { if (!isVisible) isScanPaused.value = true }` 及 `onScanResult` 入口拦截；`QRCodeSignScreen` 中 `closeQRScanning()` 与 `getQRCodeContinuation` 消费处统一置 `isQRCodeScanPause.value = true`，`suspendCancellableCoroutine` 补充 `invokeOnCancellation` 清理，并删除不可达遗留第 3 分支。
- [ ] **验收**：待设备回归验证二维码单人重试扫码与取消扫码退场期间不重复发起签到、按钮不锁死。

### 5. [P1] `WelcomeScreen` 与 `SaveFavoriteLocationDialog` 启动 IO 写入后立即销毁页面/弹窗

- **位置**：`screen/WelcomeScreen.kt:112-145`、`components/SaveFavoriteLocationDialog.kt:50-145`。
- **原因**：两处均使用自身 `rememberCoroutineScope()` 启动 `Dispatchers.IO` 写 DataStore 后立即同步导航（`popUpTo<WelcomeDestination> { inclusive = true }`）或 `onDismiss()`，组件退出组合取消作用域导致“同意协议”或“收藏/不再提醒”写入丢失。
- [x] `WelcomeScreen` 与 `SaveFavoriteLocationDialog` 均增加防重入状态，改为等待 `withContext(Dispatchers.IO)` 写盘成功后再执行导航/关闭弹窗，写盘失败时复位状态并错误上报（保持 `CancellationException` 传播）。
- [ ] **验收**：待设备回归验证首次同意协议后冷启动不再回到欢迎页、签到后保存收藏或点击“此地点附近不再提醒”重启后生效。

### 6. [P1] `CameraComponent` 异步解码、失败/取消/超量选图及退出未交付的 `Bitmap` 泄漏

- **位置**：`components/CameraComponent.kt:145-175, 221-245, 275-345, 488-520`。
- **原因**：R6.3 将单/多图相册解码迁至 `Dispatchers.IO` 后，批量解码中途异常、组件失活早退、`addCapturedPhoto` 超量拒收以及取消退出时未交付的 `photoList` 均未回收 `Bitmap`；`LaunchedEffect(pictureCount)` 与可变 `needTakePictureCount` 比较亦存在动态改数漏重置风险；`CancellationException` 传播写在切主线程与失活早退之后。
- [x] 补充 `recycleSafely()` 与明确所有权移交（`try-finally` 回收未移交/异常/取消/拒收的 `Bitmap`，未交付 `onDispose` 与 `pictureCount` 变更时清理 `photoList`）；改用 `lastPictureCount` 监听数量变化；将 `CancellationException` 重抛前移至 `runCatching` 后。
- [ ] **验收**：待设备回归验证连续多图选图、拍照中途取消返回与权限切换无内存异常或回收误用。

### 7. [P2] `PhotoSignSubViews` 丢失 `isSignForOther` 启用守卫

- **位置**：`feature/sign/photo/PhotoSignSubViews.kt:213-225, 316-318, 476-495`、`screen/PhotoSignScreen.kt:190-216`。
- **原因**：R6.1 拆分 `MultiUserPhotoSignContent` 与 `SingleSelfPhotoSignContent` 后，`BackHandler` 丢失外层 `isSignForOther == true` / `false` 条件，在 `Crossfade` 300ms 退场期间仍吞掉返回键。
- [x] 为两个子视图增加 `isActive: Boolean` 参数并接入 `BackHandler(isActive && !isCamera)` / `BackHandler(isActive)`，由 `PhotoSignScreen` 分别传入 `isSignForOther == true` / `false`。
- [ ] **验收**：待设备回归验证拍照签到页切回模式选择页连按返回正常退出。

### 8. [暂不修 · 人脸识别单独归档] `SignFaceCaptureOverlay` 外层 `BackHandler(isVisible)` 被内层遮蔽

- **位置**：`feature/sign/SignFaceRecognitionHelper.kt:102-119`、`components/FaceRecognitionComponent.kt:76-78`。
- **裁定**：人脸识别功能后续可能移除，按要求统一单独记录在 [KNOWN_BUGS.md](../KNOWN_BUGS.md) 第四节（F2），当前不修改人脸识别代码。

### 9. [P2] `CourseListScreen` 处理 `SessionExpired` 返回 `emptyList()` 而非 `null`

- **位置**：`screen/CourseListScreen.kt:162-173`。
- **原因**：`CourseListController` 仅在 `fetchAllCourses()` 返回 `null` 时中止后续动作；返回 `emptyList()` 会在跳转登录页转场动画期间误清保存快照并在过期会话上触发 IM/课表轮询。
- [x] `CourseListFetchResult.SessionExpired` 分支改为返回 `null`。

### 10. [P2] `LocationRepository` 同坐标去重/删除语义与 `updateData` 内标记重置

- **位置**：`data/location/LocationRepository.kt:41-85`。
- **原因**：R6.2 `FavoriteLocationSettingDialog` 改用 `sameCoordinatesAs` 判定选中态后，若存在历史同坐标重复记录会出现多选，且 `removeFavoriteLocation` 仅 `indexOfFirst` 删除首条而 UI/地图 `removeAll` 清除全部，导致重进后“复活”；`updateFavoriteLocation` / `removeFavoriteLocation` 未在 `updateData` lambda 开头重置外部布尔标记。
- [x] `addFavoriteLocation` 按同坐标去重覆盖；`removeFavoriteLocation` 改为 `filterNot { it.sameCoordinatesAs(target) }` 与 UI/地图统一语义；两处 `updateData` lambda 开头重置局部布尔状态。
- [x] **验收**：`LocationRepositoryTest.duplicateCoordinateFavoritesDeduplicateOnAddAndClearAllOnRemoveAndSaveSelectedIsolated` 通过（同步补齐 `saveClassSelectedLocation`、`readFavoriteLocations` 及目标不存在更新返回 `null` 断言）。

### 11. [P2] `OtherUserSelectorComponent` 加载完成前未禁用签到按钮

- **位置**：`components/OtherUserSelectorComponent.kt:676-715`、`feature/sign/SignExecutionState.kt:64-78`。
- **原因**：进入页面后 DataStore 首次 IO 返回前用户可提前点签到，随后 `initializeStatuses` 会覆写索引 0 状态；在 R5 拆分为 `copy(isSuccess = null)` 后还会保留旧错误文案触发错误渲染态。
- [x] 底部签到按钮与 FAB 统一受 `isSigning.value.not() && isDatastoreLoadReady` 约束；`SignExecutionStateHolder.initializeStatuses` 保护已有进度的索引 0 状态不被重置为 `null`。
- [x] **验收**：`SignExecutionFlowTest.initializeStatusesPreservesInProgressSelfStatus` 通过。

### 12. [P3] 并发回写、单飞保护、测试隔离与单测补盲

- **位置**：
  - `shell/AppClientConfig.kt`、`ChaoxingExternalCourseProvider.kt:53`
  - `feature/sign/SignActivityStageScaffold.kt:61-102`
  - `feature/sign/SignExecutionEffectHost.kt:45`
  - `signer/ChaoxingSignHandler.kt:123`
  - `screen/GroupListScreen.kt:128, 388-408`
  - `app/src/test/.../{ChaoxingClientConfigTest,TooltipRepositoryTest,SignCaptchaAndLocationHelperTest,SignExecutionFlowTest}.kt`
- [x] `AppClientConfig` 新增 `bindIfUnboundFromPreferences` 与 `resetForTest`，`ChaoxingExternalCourseProvider` 仅在未绑定时初始化，避免覆盖主进程最新配置；
- [x] `SignActivityStageScaffold` 重试增加单飞 `loadJob` 保护；
- [x] `SignExecutionEffectHost` 将 `stateHolder` 纳入 `LaunchedEffect` key；
- [x] `ChaoxingSignHandler.storedValue` 补 `@Volatile`；
- [x] `GroupListScreen` 群聊星标点击改用 `Mutex` 串行化并补 `runCatching`（含 `CancellationException` 传播）；
- [x] 补齐回归单测：`ChaoxingClientConfigTest`（`AppClientConfig` 隔离与 `bindIfUnboundFromPreferences`、临时目录迁 `.temp/`）、`TooltipRepositoryTest`（12 个 key 逐键隔离断言 + 空参幂等）、`SignCaptchaAndLocationHelperTest`（跨用户定位收紧隔离）、`SignExecutionFlowTest`（`startContinuousSigning` 过期重试与完成流程）。

## 验证记录

| 项目 | 补修后验证结果 |
| --- | --- |
| `:app:compileDebugKotlin`、`:app:assembleDebug`、`git diff --check` | 通过（0 Kotlin 编译警告，日志见 `.temp/r5-r7-review-fix.log`） |
| 全仓 23 个定向单测类（含 R0–R7 与本轮新增 6 项回归测试） | **23 类、90 项全部通过**（失败 0、错误 0、跳过 0） |
| 架构与规范扫描（反向依赖 / UI 直写 DataStore / `try-catch` / `check` & `require`） | 全部为 0 |
| Android 设备回归 | 未执行；#1、#3、#4、#5、#6、#7 及 R0 手测表待真机回归 |

复跑本次编译、打包与定向测试命令：

```powershell
.\gradlew.bat :app:compileDebugKotlin :app:testDebugUnitTest --tests *OtherUserUiStateTest --tests *OtherUserRepositoryTest --tests *DragAutoScrollTest --tests *TagRulesTest --tests *TagChangesTest --tests *TagRepositoryTest --tests *TagFilterTest --tests *SettingsRepositoryTest --tests *SettingsCommandParserTest --tests *AppStartupTest --tests *AppExternalEventTest --tests *CourseOrderTest --tests *CourseRepositoryTest --tests *CourseNavTypesTest --tests *CourseListSaverTest --tests *CourseListControllerTest --tests *ChaoxingClientConfigTest --tests *SignDestinationMapperTest --tests *SignExecutionFlowTest --tests *LocationRepositoryTest --tests *TooltipRepositoryTest --tests *SignCaptchaAndLocationHelperTest --tests *GroupRepositoryTest :app:assembleDebug --rerun --console=plain *> .temp\r5-r7-review-fix.log
```
