# StarSign 已知缺陷修复 TODO（非人脸范围）

> 分支：`fix/known-bugs`（基于 `main`）  
> 来源清单：[docs/KNOWN_BUGS.md](./docs/KNOWN_BUGS.md)  
> 范围说明：当前环境无人脸识别测试条件，**暂不处理人脸识别相关缺陷**（即 `KNOWN_BUGS.md` 中的 `#1`、`#2`、`F1`–`F3`）；本清单追踪其余所有非人脸已知缺陷（`#3`–`#14`）。

---

## 延后项（人脸识别相关，暂不修复）

- `KNOWN_BUGS #1` [P1]：`UserSettingsDialog` 拍照返回后人脸照片区重置折叠，导致照片无法自动进入裁剪/上传且草稿丢失
- `KNOWN_BUGS #2` [P1]：克隆登录场景下，`OtherUserSelectorComponent` 的人脸状态图标与用户行下标错位
- `KNOWN_BUGS F1` [P1]：上传前 `.remove()` 移除 `capturedBitmaps`，导致保存新拍人脸照片弹窗失效与重试失败
- `KNOWN_BUGS F2` [P2]：`SignFaceCaptureOverlay` 外层 `BackHandler` 被内层无条件 `BackHandler` 遮蔽
- `KNOWN_BUGS F3` [P3]：人脸使用统计与保存弹窗的 `runCatching` 未传播 `CancellationException`

---

## Batch 1：核心签到流程与状态流转（P1 `#7`、`#8`、`#10` + 紧密关联 P2 `#12`、`#13`）

- [x] **#7 [P1] 滑块验证码二次提交丢弃返回值，且缺少取消清理与并发重试隔离**
  - 检查 `executeSignWithCaptcha` 二次 `performSign(resolution.validate)` 返回值，支持有限重试次数并在超限后抛出 `ChaoxingSigner.CaptchaCheckException`
  - 为 `suspendCancellableCoroutine` 补充 `invokeOnCancellation` 清理弹窗与续体状态
  - `OtherUserSelectorComponent` 在 `isSigning.value == true` 或已有重试进行中时禁用/串行化单行重试，防止覆盖页面单槽 `captchaValidateParams`
  - 补充单元测试覆盖二次校验失败重试、取消清理
- [x] **#8 [P1] 主账号“已签到”场景下遇无效位置清空共享 `locationData` 但不中止后续代签**
  - 将 `ChaoxingSignHandler` 位置失效中止判据与本次选点确认有效状态对齐（排除预置的 `isCurrentAlreadySigned`）
  - 需定位活动在 `locationSnapshot == null` 时提前 `checkPredictable` 拦截，避免发出 `(-1, -1)` 异常参数
  - 补充单元测试覆盖主账号已签到 + 首位代签位置无效中止链路
- [x] **#10 [P1] 静态二维码直入遇 `QRCodeExpiredException` 无界面 500ms 无限循环刷接口**
  - 静态码直入（`destination.staticQRCode != null`）改为单次 `startSigning`，并在 `startContinuousSigning` 补充 `retryOnQRCodeExpired` 守卫
  - 补充单元测试覆盖静态码过期不循环
- [x] **#12 [P2] `ChaoxingSignStatus` 二次状态迁移不清理旧字段**
  - `asLoading()` 清空 `isSuccess` / `error` / `errorException`；`asSuccess()` 与 `asSuccessForLate()` 显式重置无关字段；`asLoadingCleared()` 无条件置 `isLoading = false`
  - 核对 `SignResultCard` 渲染分支并补充单元测试
- [x] **#13 [P2] `ChaoxingSignHandler` 设备码重置与会话失效落库回调未包 `runCatching`**
  - 对 `onResetSelfDeviceCode` / `onResetOtherDeviceCode` / `onMarkSessionObsoleted` 包裹 `runCatching`（透传 `CancellationException`）
  - 在 `startSigning` / `startContinuousSigning` 外层使用 `try-finally` 保证终态事件与状态复位，补充单元测试

---

## Batch 2：地图定位与扫码解码（P1 `#9`、`#11`）

- [x] **#9 [P1] `BaiduMapSession` 反地理编码竞态、失败卡死“加载中...”与未校验 `BDLocation.locType`**
  - 为反地理编码增加递增请求序号守卫与失败回调，避免迟到结果覆盖较新选点或永久卡在 `"加载中..."`
  - 在所有选点入口统一复位 `isNeedLocationDescribe = false`
  - `onReceiveLocation` 校验 `BDLocation.locType` 与合法经纬度范围（排除 `Double.MIN_VALUE` / `(0, 0)` 等无效定位）
  - 提取纯逻辑校验与序号守卫并补充单元测试
- [x] **#11 [P1] `QRCodeScanComponent` 相册选图在主线程同步执行 `InputImage.fromFilePath`**
  - 迁至 `Dispatchers.IO` 使用 `decodePhotoBitmap(uri)?.scaleDownToMaxDimension()` 解码并构造 `InputImage.fromBitmap(bitmap, 0)`
  - 在完成、异常与取消路径妥善回收 `Bitmap` 并关闭 `galleryScanner`

---

## Batch 3：导航恢复与用户管理健壮性（P2 `#3`、`#4`、`#5`、`#6`）

- [x] **#3 [P2] 多处弹窗向 `dialogSnackbarHost` 报错/提示后立即关闭弹窗**
  - `OtherUserSessionRepairDialog` / `OtherUserScreen` / `OtherUserSelectorComponent` 修复成功提示改发至外层页面级 `snackbarHost`
  - 账密添加与链接导入保存失败时保留弹窗与用户输入，确保 `dialogSnackbarHost` 错误提示可见并可重试
- [x] **#4 [P2] 标签颜色选择纯白（`#FFFFFFFF`）与 `TAG_COLOR_UNSPECIFIED = -1L` 碰撞**
  - 写入改用无符号 32 位 ARGB（`color.toArgb().toUInt().toLong()`），读取兼容旧负数与新无符号值
  - 补充单元测试覆盖纯白往返、旧负数兼容与 `-1L` 未指定语义
- [x] **#5 [P2] 用户管理与代签选择器交互防重、空安全、线程与布局健壮性**
  - 账密添加“添加”、链接导入/分享与会话修复“重新登录”增加请求中禁用防连点
  - `OtherUserScreen` 读取剪贴板前校验 `clip.itemCount > 0`
  - 分享链接生成包 `runCatching` 并消除 `ChaoxingHttpClient.instance!!` 强解包
  - `TagEditorDialog` 增加垂直滚动支持多标签场景
  - `OtherUserSelectorComponent` 仅在 `Dispatchers.IO` 做读取与纯计算，UI 状态列表更新切回主线程
  - `OtherUserSelectionList` 非开发者模式点击人脸图标不触发无效写入与震动
  - `OtherUserSelectorComponent` 重试入口统一 `runCatching` 并重抛 `CancellationException`（已于 Batch 1 完成）
- [x] **#6 [P2] Activity 重建时可能重复消费已处理的启动 Intent**
  - `MainActivity` 区分首次启动、状态恢复与 `onNewIntent`，通过 `onSaveInstanceState` 持久化未消费队列与递增序号，确保已完成请求不重放、未处理请求不丢失
  - 补充 `AppExternalEventTest` 覆盖恢复与去重逻辑

---

## Batch 4：签到页交互、拍照、相机方向/权限与规范收敛（P2 `#14`）

- [x] **#14.1 [P2] 选点后无条件开签与弹窗草稿/双击问题**
  - `LocationSignScreen` 与 `QRCodeSignScreen` 补齐 `pendingAutoSignAction`，区分手动改点与缺位置续签
  - `GetLocationComponent` 与 `SignLocationPickerOverlay` 确认按钮防双击；手动坐标弹窗使用草稿态取消可还原；编辑选中收藏点后同步刷新顶部文案
- [x] **#14.2 [P2] 拍照签到历史缺陷（`PhotoSignSubViews.kt`）**
  - `SingleSelfPhotoSignContent` 迁移至 `executeSignWithCaptcha`，上传失败路径回收 `stylized` Bitmap
  - `MultiUserPhotoSignContent` 使用按目标行映射的 `userPhotoBitmaps` 恢复预览与跨批重试、回收临时 `stylized` Bitmap、保护 `combinedUserList[imageIndex]` 越界
- [x] **#14.3 [P2] 5 个签到页陈旧 `isAlwaysForceSign` 捕获**
  - 全量改用 `rememberUpdatedState` 确保偏好页修改后切回即时生效
- [x] **#14.4 [P2] 相机拍照方向与权限体验**
  - `CameraComponent` 与 `Bitmap.kt` 处理 EXIF Orientation / `ImageProxy.imageInfo.rotationDegrees` 纠正竖屏横置问题（含单测）
  - `QRCodeScanComponent` 修复首次未授权误显“相机权限已被禁止”
  - 相机、扫码、定位三处权限永久拒绝后补充跳转系统应用设置页入口
- [x] **#14.5 [P2] 基线 `suspend` `runCatching` 漏传 `CancellationException` 与杂项**
  - 补齐 `ChaoxingSignHelper`、`ChaoxingCourseHelper`、`QRCodeSignScreen`（含主线程快照与单飞取消）、`GroupListScreen`、`PhotoSignSubViews` 的 `CancellationException` 传播
  - 修复 `ChaoxingSignHelper.resolveRedirectTarget` 字段 `"endtime"` 大小写与 `SignOutRedirectTips` 透传 `isCloneSession`
  - 修复克隆模式下 `CourseListScreen` 会话过期清理 `ChaoxingHttpClient.cloneInstance` 并退出克隆模式回退主账号课程页

---

## 验证标准

- 每个 Batch 完成后运行 `:app:compileDebugKotlin` 及对应定向 `:app:testDebugUnitTest`，全部通过后再做本地 `git commit`（严格仅暂存本次相关文件）。
- 全部 Batch 完成后运行完整定向单测套件（23+ 测试类）与 `:app:assembleDebug` 打包验证，并将日志写入 `.temp/`。
