# StarSign 已知基线缺陷清单

> 记录来源：对照各阶段重构前的 `main` 基线复核发现的历史既有缺陷（R1–R2：`751cce9`；R3–R4：`e2ea2a9`；R5–R7：`1e83759`）。
>
> 处理原则：按 [docs/archive/TODO.md](./archive/TODO.md)“发现行为缺陷单独记录，不夹带修复”的迁移约束，本清单中的问题在 R0–R7 架构重构主线稳定后统一排期修复。
> - 由重构本身新引入或放大的问题已分别在 [R2_REVIEW_TODO.md](./archive/R2_REVIEW_TODO.md)、[R3_R4_REVIEW_TODO.md](./archive/R3_R4_REVIEW_TODO.md) 和 [R5_R7_REVIEW_TODO.md](./archive/R5_R7_REVIEW_TODO.md) 中追踪并归档。
> - **当前进展（`fix/known-bugs` 分支）**：非人脸缺陷（`#3`–`#14`）已全部修复并补充单测，详见根目录 [TODO.md](../TODO.md)。
> - **搁置项**：原清单中所有人脸识别相关缺陷（原 `#1`、`#2`、`F1`–`F3`）因当前暂用不上，已统一迁入搁置目录 [docs/deferred/FACE_RECOGNITION_BUGS.md](./deferred/FACE_RECOGNITION_BUGS.md)。

---

## 一、用户管理与代签选择器（R1–R2 复核记录）

> 原 `#1`（`UserSettingsDialog` 拍照返回人脸照片区重置折叠）与原 `#2`（克隆登录下 `OtherUserSelectorComponent` 人脸状态图标下标错位）已迁入 [docs/deferred/FACE_RECOGNITION_BUGS.md](./deferred/FACE_RECOGNITION_BUGS.md)。

### 3. [P2] ~~多处弹窗向 `dialogSnackbarHost` 报错/提示后立即关闭弹窗，提示瞬间被销毁~~（已修复 · `2a9f1b6`）

- **基线确认**：`main` @ `751cce9` 已存在。
- **涉及位置**：
  - `app/src/main/java/io/starsign/app/feature/otheruser/OtherUserSessionRepairDialog.kt` + `screen/OtherUserScreen.kt` / `components/OtherUserSelectorComponent.kt`
  - `app/src/main/java/io/starsign/app/screen/OtherUserScreen.kt`（账密添加 / 链接导入保存失败）
- **修复结果**：会话修复成功提示改由外层页面级 `snackbarHost` 展示；账密添加与链接导入保存失败时保留弹窗与用户输入，确保 `dialogSnackbarHost` 错误提示可见并可重试。

---

### 4. [P2] ~~标签颜色选择纯白（`#FFFFFFFF`）会与 `TAG_COLOR_UNSPECIFIED = -1L` 碰撞~~（已修复 · `2a9f1b6`）

- **基线确认**：`main` @ `751cce9` 已存在。
- **涉及位置**：
  - `app/src/main/java/io/starsign/app/feature/otheruser/tags/TagEditorDialog.kt`
  - `app/src/main/java/io/starsign/app/feature/otheruser/tags/TagColors.kt`
  - `app/src/main/java/io/starsign/app/feature/otheruser/tags/NewTagForm.kt`
- **修复结果**：写入改为无符号 32 位 ARGB（`encodeTagColor`），读取端（`resolveTagColor`）兼容历史有符号负数与新版无符号值，纯白与 `-1L` 不再碰撞（已补 `TagRulesTest` 单测）。

---

### 5. [P2] ~~交互防重、空安全、线程与布局健壮性历史问题~~（已修复 · `5e2a650` / `2a9f1b6`）

- **防连点**：账密添加“添加”、链接导入/分享与会话修复“重新登录”均补齐请求中禁用状态。
- **空剪贴板保护**：`OtherUserScreen.kt` 链接导入粘贴剪贴板前校验 `clip.itemCount > 0`。
- **分享链接异常捕获与空安全**：`OtherUserScreen.kt` 分享链接生成包 `runCatching` 并消除 `ChaoxingHttpClient.instance!!` 强解包。
- **标签管理弹窗多标签滚动**：`TagEditorDialog.kt` 为内容列增加 `verticalScroll(rememberScrollState())`。
- **后台线程读写分离**：`OtherUserSelectorComponent.kt` 仅在 `Dispatchers.IO` 执行 DataStore 读取与纯过滤排序，UI 状态更新均在主线程。
- **非开发者模式点击人脸图标**：`OtherUserSelectionList.kt` 在非开发者模式关闭点击与震动，避免无效状态写入。
- **重试入口统一兜底**：`OtherUserSelectorComponent.kt` 统一通过 `launchRetrySign` 包裹 `runCatching` 并重抛 `CancellationException`。

---

## 二、应用入口与导航（R3–R4 复核记录）

### 6. [P2] ~~Activity 重建时可能重复消费已处理的启动 Intent~~（已修复 · `2a9f1b6`）

- **涉及文件**：`app/src/main/java/io/starsign/app/MainActivity.kt`、`app/src/main/java/io/starsign/app/shell/AppExternalEvent.kt`、`app/src/main/java/io/starsign/app/shell/StarSignApp.kt`。
- **修复结果**：`ExternalEventQueue` / `AppExternalEvent` / `ExternalSignRequest` 支持 JSON 序列化，通过 `MainActivity.onSaveInstanceState` 与 `restoreOrInitializeExternalEventQueue` 区分冷启动与状态恢复（已消费启动 Intent 不重放、未消费事件与递增序号不丢失），`pendingExternalQueryTipsEventId` 改用 `rememberSaveable`（已补 `AppExternalEventTest` 单测，待真机旋转复验）。
- **关联参考**：与 [R3–R4 复核清单](./archive/R3_R4_REVIEW_TODO.md) 第 1 项区分。

---

## 三、签到流程、地图与扫码（R5–R7 复核记录，不含人脸识别）

### 7. [P1] ~~滑块验证码二次提交丢弃返回值，且缺少取消清理与并发重试隔离~~（已修复 · `5e2a650`）

- **涉及位置**：
  - `app/src/main/java/io/starsign/app/feature/sign/SignCaptchaAndLocationHelper.kt`
  - `app/src/main/java/io/starsign/app/components/OtherUserSelectorComponent.kt`
- **修复结果**：`executeSignWithCaptcha` 校验二次 `performSign(resolution.validate)` 返回值，支持有限次重试并在超限后抛出 `ChaoxingSigner.CaptchaCheckException`；在 `invokeOnCancellation` 中清理弹窗状态；`OtherUserSelectorComponent` 在 `isSigning` 或单行重试期间互斥禁用并发入口（已补 `SignCaptchaAndLocationHelperTest` 单测）。

---

### 8. [P1] ~~主账号“已签到”场景下遇无效位置清空共享 `locationData` 但不中止后续代签~~（已修复 · `5e2a650`）

- **涉及位置**：
  - `app/src/main/java/io/starsign/app/entity/ChaoxingLocationSignEntity.kt`
  - `app/src/main/java/io/starsign/app/feature/sign/SignExecutionState.kt`
  - `app/src/main/java/io/starsign/app/signer/ChaoxingSignHandler.kt`
  - `app/src/main/java/io/starsign/app/feature/sign/SignCaptchaAndLocationHelper.kt`
- **修复结果**：`SignExecutionStateHolder.hasAnySucceeded()` 排除预置的 `isCurrentAlreadySigned`；4 个定位相关签到页接入 `locationTighteningTracker::isCurrentLocationConfirmedValid` 对齐中止判据；`executeWithLocationTightening` 对需定位活动在 `currentLocation == null` 时提前 `checkPredictable` 拦截（已补 `SignExecutionFlowTest` / `SignCaptchaAndLocationHelperTest` 单测）。

---

### 9. [P1] ~~`BaiduMapSession` 反地理编码无请求序号防竞态、失败静默卡死“加载中...”，且未校验 `BDLocation.locType`~~（已修复 · `247ef90`）

- **涉及位置**：
  - `app/src/main/java/io/starsign/app/feature/location/BaiduLocationGuard.kt`
  - `app/src/main/java/io/starsign/app/feature/location/BaiduMapSession.kt`
  - `app/src/main/java/io/starsign/app/components/GetLocationComponent.kt`
  - `app/src/main/java/io/starsign/app/components/FavoriteLocationSettingComponent.kt`
- **修复结果**：新增 `ReverseGeoCodeRequestGuard` 与 `isValidBaiduLocation` / `isValidMapCoordinate`，接入反地理编码失败恢复与全入口 `isNeedLocationDescribe = false` 复位，拦截非法 `locType`、`Double.MIN_VALUE` 及 `(0, 0)` 坐标（已补 `BaiduLocationGuardTest` 单测）。

---

### 10. [P1] ~~静态二维码直入遇 `QRCodeExpiredException` 无界面 500ms 无限循环刷接口~~（已修复 · `5e2a650`）

- **涉及位置**：
  - `app/src/main/java/io/starsign/app/screen/QRCodeSignScreen.kt`
  - `app/src/main/java/io/starsign/app/signer/ChaoxingSignHandler.kt`
- **修复结果**：静态码直入改走单次 `startSigning`；`startContinuousSigning` 亦增加 `retryOnQRCodeExpired` 参数守卫（已补 `SignExecutionFlowTest` 单测）。

---

### 11. [P1] ~~`QRCodeScanComponent` 相册选图在主线程同步执行 `InputImage.fromFilePath`（ANR / OOM 风险）~~（已修复 · `247ef90`）

- **涉及位置**：`app/src/main/java/io/starsign/app/components/QRCodeScanComponent.kt`。
- **修复结果**：迁至 `Dispatchers.IO` 使用 `decodePhotoBitmap(uri)?.scaleDownToMaxDimension()` 构造 `InputImage.fromBitmap(bitmap, 0)`，并在完成、失败、取消路径安全回收 `Bitmap` 与关闭 `galleryScanner`。

---

### 12. [P2] ~~`ChaoxingSignStatus` 二次状态迁移不清理旧字段~~（已修复 · `5e2a650`）

- **涉及位置**：
  - `app/src/main/java/io/starsign/app/entity/ChaoxingSignStatus.kt`
  - `app/src/main/java/io/starsign/app/feature/sign/SignResultCard.kt`
- **修复结果**：`asLoading()` / `asSuccess()` / `asSuccessForLate()` 显式清理过期字段，`asLoadingCleared()` 无条件复位 `isLoading = false`（已补 `SignExecutionFlowTest` 单测）。

---

### 13. [P2] ~~`ChaoxingSignHandler` 设备码重置与会话失效落库回调未包 `runCatching`，异常可使 `isSigning` 永久卡死~~（已修复 · `5e2a650`）

- **涉及位置**：`app/src/main/java/io/starsign/app/signer/ChaoxingSignHandler.kt`。
- **修复结果**：对 `onResetSelfDeviceCode` / `onResetOtherDeviceCode` / `onMarkSessionObsoleted` 包裹 `runCatching`（透传 `CancellationException`），并在 `startSigning` / `startContinuousSigning` 外层用 `try-finally` 保证终态事件与状态复位（已补 `SignExecutionFlowTest` 单测）。

---

### 14. [P2] ~~签到页、地图与相机其余历史交互及规范问题汇总~~（已修复 · `14e3f35`）

- **选点后无条件开签与弹窗草稿/双击**：`LocationSignScreen`、`QRCodeSignScreen` 补齐 `pendingAutoSignAction`；`GetLocationComponent` 与 `SignLocationPickerOverlay` 确认防双击、手动坐标弹窗草稿隔离、收藏点编辑同步刷新顶部文案。
- **拍照签到历史缺陷**：`SingleSelfPhotoSignContent` 迁至 `executeSignWithCaptcha` 并确保失败回收 `stylized` Bitmap；`MultiUserPhotoSignContent` 改用 `userPhotoBitmaps` 恢复多图预览与跨批单行重试、回收临时 Bitmap 并防止索引越界。
- **陈旧 `isAlwaysForceSign` 捕获**：5 个签到页均改用 `rememberUpdatedState`。
- **相机拍照方向与权限体验**：`Bitmap.kt` / `CameraComponent.kt` 校正 EXIF Orientation 与 `ImageProxy.imageInfo.rotationDegrees`（已补 `BitmapOrientationTest` 单测）；修复 `QRCodeScanComponent` 首次未授权文案，并为相机、扫码、定位永久拒绝提供跳转系统应用设置页入口。
- **协程取消传播与杂项**：补齐 `ChaoxingSignHelper`、`ChaoxingCourseHelper`、`QRCodeSignScreen`（含主线程快照与单飞取消）、`GroupListScreen`、`PhotoSignSubViews` 的 `CancellationException` 传播；`resolveRedirectTarget` 兼容 `"endtime"`，`SignOutRedirectTips` 透传 `isCloneSession`；克隆模式下 `CourseListScreen` 会话过期退出克隆模式并清理 `cloneInstance`。

---

## 四、签到协议对齐与排查新增待修复项（2026-12-25）

### 15. [P0] `preSign` 仍无条件调用已废弃的 `/pptSign/analysis` 与 `/pptSign/analysis2`（待修复）

- **发现时间与来源**：`2026-12-25`，结合诊断日志与正版「学在西电」`6.5.1` 实抓文档复核。
- **涉及位置**：
  - `app/src/main/java/io/starsign/app/signer/ChaoxingSigner.kt`（`handlePreSignResponse` 第 361 行调用 `if (!isOldSignVersion) postAnalysis()`；`URL_ANALYSIS` / `URL_AFTER_ANALYSIS2` 第 68–70 行；`postAnalysis` / `postAfterAnalysis` 第 386–410 行）
  - `app/src/main/java/io/starsign/app/api/ChaoxingHttpRequester.kt`（第 199–200 行 WebView AJAX 路径表，清理时可同步复核）
- **问题描述与证据**：
  1. **与正版客户端行为不符**：正版「学在西电」实抓（[docs/qrcode_sign_capture.md](./qrcode_sign_capture.md) 第六部分 `#1359`–`#1380`、[docs/qrcode_location_sign_capture.md](./qrcode_location_sign_capture.md) `#774`–`#852`、[docs/captured_sign_fields.md](./captured_sign_fields.md)）均证实，**无论首次签到还是已签到重复扫码，正版客户端全程不请求 `/pptSign/analysis` 与 `/pptSign/analysis2`**；当前代码甚至在已签到账号重新进入 `preSign` 时也会先发完这两条请求再判定 `ALREADY_SIGNED`。
  2. **存在阻断全部新版签到的高危风险**：`ChaoxingSigner.kt:397` 存在强校验 `requirePredictable(code != null) { "无法解析签到分析数据" }`，一旦超星下线或变更该废弃接口，所有新版签到均会在 `preSign` 阶段直接报错中止（另见 [docs/UPSTREAM_1_21_SIGNING_DIFF.md](./UPSTREAM_1_21_SIGNING_DIFF.md) 第三节第 1 项）。
- **修复建议**：
  1. 移除 `handlePreSignResponse` 中 `if (!isOldSignVersion) postAnalysis()` 调用，并清理或标 `@Deprecated` 处理 `postAnalysis` / `postAfterAnalysis`。
  2. 顺带评估已签到短路提示优化：官方在已签到重复扫码时于 `preSign` 直接返回结果页（`var signstatus = 1;`）且绝不发二次 `POST /pptSign/stuSignajax`；当前 `PredictedAlreadySignedException` 提示「重复签到」易与设备码风控「同一设备不允许重复签到」混淆，且 `ChaoxingSignStatus.isBypassCheckingRequired` 允许绕过预检强行提交，后续可同步优化文案并收紧绕过入口。
