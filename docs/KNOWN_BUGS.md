# StarSign 已知基线缺陷清单（待统一修复）

> 记录来源：对照各阶段重构前的 `main` 基线复核发现的历史既有缺陷（R1–R2：`751cce9`；R3–R4：`e2ea2a9`；R5–R7：`1e83759`）。
>
> 处理原则：按 [TODO.md](../TODO.md)“发现行为缺陷单独记录，不夹带修复”的迁移约束，本清单中的问题**不阻塞当前架构重构主线（R0–R7）**，待结构稳定后统一排期修复。  
> 注：由重构本身新引入或放大的问题不放此处，分别在 [R2_REVIEW_TODO.md](./R2_REVIEW_TODO.md)、[R3_R4_REVIEW_TODO.md](./R3_R4_REVIEW_TODO.md) 和 [R5_R7_REVIEW_TODO.md](./R5_R7_REVIEW_TODO.md) 中追踪；**人脸识别模块相关问题统一单独归档于文末第四节，当前暂不修复**。

---

## 一、用户管理与代签选择器（R1–R2 复核记录）

### 1. [P1] `UserSettingsDialog` 拍照返回后人脸照片区重置折叠，导致照片无法自动进入裁剪/上传且草稿丢失

- **基线确认**：`main` @ `751cce9` 已存在（原 `OtherUserScreen.kt` 1536、1871–1875、3380–3401 行）。
- **当前位置**：
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/screen/OtherUserScreen.kt:145-149, 267-311, 814-817`
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/feature/otheruser/UserSettingsDialog.kt:93, 226-236`
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/components/FacePhotoControlComponent.kt:217-222`
- **现象与根因**：
  - 在用户设置弹窗中展开“设置用户人脸识别照片”并点击拍照时，`dialog` 切换为 `DialogState.Camera(...)`，`UserSettingsDialog` 离开组合被销毁，其本地状态（`isFacePhotoSectionExpanded`、未保存的 `selectedTags`、`selectedFid`、`schoolChoices`）全部丢失。
  - 拍照返回 `DialogState.Settings(id)` 后弹窗重建，`isFacePhotoSectionExpanded` 默认回落为 `false`；`CollapsibleSettingsSection` 的 `AnimatedVisibility(visible = false)` 不组合 `FacePhotoControlComponent`，导致 `LaunchedEffect(pendingCapturedBitmap)` 不会执行。
  - 用户看到折叠界面误以为拍照失败而关闭弹窗时，`OtherUserScreen.kt:147-149` 的 `LaunchedEffect(dialog)` 会清空 `pendingPhoto`，照片静默丢失。
- **修复思路**：
  - 当返回 `DialogState.Settings` 且存在匹配的 `pendingFacePhotoBitmap` 时自动展开人脸照片区（或将相机改为叠加在设置弹窗之上的独立覆盖层而不销毁 `UserSettingsDialog`，同时保留未保存的标签/学校草稿）。

---

### 2. [P1] 克隆登录场景下，`OtherUserSelectorComponent` 的人脸状态图标与用户行下标错位

- **基线确认**：`main` @ `751cce9` 已存在（原 `OtherUserSelectorComponent.kt` 633–665 行）。
- **当前位置**：
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/components/OtherUserSelectorComponent.kt:352-383, 568`
- **现象与根因**：
  - `352-367` 行按 DataStore 原始顺序 `data` 构建 `faceRecognitionData.imageIconList`；
  - `371-383` 行随后按 `it.phoneNumber != clonePhoneNumber` 将克隆目标置顶排序写入 `signUserList`；
  - `568` 行渲染时直接用展示下标 `i` 读取 `faceRecognitionData.imageIconList.value.getOrNull(i)`。当 `isCloneSession == true` 且克隆用户原本不在列表首位时，人脸识别照片状态图标会错挂到其他用户行上。
- **修复思路**：
  - 先计算最终展示顺序（排序后的 `displayedUsers`），再统一生成 `signUserList` 与 `faceRecognitionData.imageIconList`（或在 R5 中改为按 `phoneNumber` 映射而非下标数组）。

---

### 3. [P2] 多处弹窗向 `dialogSnackbarHost` 报错/提示后立即关闭弹窗，提示瞬间被销毁

- **基线确认**：`main` @ `751cce9` 已存在。
- **当前位置**：
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/feature/otheruser/OtherUserSessionRepairDialog.kt:162-166` + `screen/OtherUserScreen.kt:264` / `components/OtherUserSelectorComponent.kt:177`（修复成功后向弹窗内 `dialogSnackbarHost` 弹“已成功修复”，下一行立即关闭弹窗销毁 host 与协程作用域）。
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/screen/OtherUserScreen.kt:448-454`（账密添加保存失败后向 `dialogSnackbarHost` 报错，紧接着 `page.dismiss(DialogState.Input)`）。
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/screen/OtherUserScreen.kt:531-537`（链接导入保存失败后向 `dialogSnackbarHost` 报错，紧接着 `page.dismiss(DialogState.Link)`）。
- **修复思路**：
  - 关闭弹窗后仍需展示的成功/失败提示改用外层页面级 `snackbarHost`（或 `Toast`）；对于导入/保存失败的场景，也可以选择保留弹窗不关闭，让用户看到 `dialogSnackbarHost` 提示并修正输入重试。

---

### 4. [P2] 标签颜色选择纯白（`#FFFFFFFF`）会与 `TAG_COLOR_UNSPECIFIED = -1L` 碰撞

- **基线确认**：`main` @ `751cce9` 已存在。
- **当前位置**：
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/feature/otheruser/tags/TagEditorDialog.kt:116`
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/feature/otheruser/tags/TagColors.kt:14-21`
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/feature/otheruser/tags/NewTagForm.kt:208-215`
- **现象与根因**：
  - `Color.White.toArgb()` 返回 `Int` 值 `-1`，经 `.toLong()` 符号扩展后为 `-1L`，与 `TAG_COLOR_UNSPECIFIED = -1L` 完全相等；且 `HsvColorPicker` 默认圆心色即为纯白。用户选中纯白保存后，读取展示时会被误判为“未指定颜色”而渲染为深灰/浅灰。
- **修复思路**：
  - 写入时改用无符号 32 位 ARGB（`color.toArgb().toUInt().toLong()`，范围 `0..0xFFFFFFFFL`，与 `-1L` 互不重叠），读取端保持兼容旧负数与新无符号正数（`TAG_COLOR_UNSPECIFIED` 仍为 `-1L`，其余 `Color(value)` 取低 32 位即可）。

---

### 5. [P2] 交互防重、空安全、线程与布局健壮性历史问题

- **防连点缺失**：
  - `screen/OtherUserScreen.kt:421-458`（账密添加“添加”按钮）与 `feature/otheruser/OtherUserSessionRepairDialog.kt:149-179`（“重新登录”按钮）缺少请求中禁用状态，双击会并发触发两次登录与写库。
- **空剪贴板项潜在崩溃**：
  - `screen/OtherUserScreen.kt:492-494` 直接调用 `primaryClip?.getItemAt(0)`，未像 `367` 行一样校验 `clip.itemCount > 0`，遇到空 `ClipData` 会抛出 `IndexOutOfBoundsException`。
- **分享链接缺少异常捕获与空安全**：
  - `screen/OtherUserScreen.kt:560-580` 协程内调用 `ChaoxingOtherUserHelper.getSharedUrl(...)` 未包 `runCatching`，且强解包 `ChaoxingHttpClient.instance!!`。
- **标签管理弹窗多标签不可滚动**：
  - `feature/otheruser/tags/TagEditorDialog.kt:105-134` 的 `Column { NewTagForm(...); TagDirectory(...) }` 无 `verticalScroll`，标签较多时会超出弹窗可视区无法滚动。
- **后台线程写 UI 状态列表**：
  - `components/OtherUserSelectorComponent.kt:368-383` 在 `withContext(Dispatchers.IO)` 中直接修改 `signStatus`（`MutableList`）和 Compose `SnapshotStateList` `signUserList`，建议只把 DataStore 读取与纯计算放在 `IO`，状态写入切回主线程。
- **非开发者模式点击人脸图标产生无效写入与震动**：
  - `feature/otheruser/selector/OtherUserSelectionList.kt:146` 点击人脸图标始终触发震动并写入 `inspectingFaceImagePhoneNumber`，即使当前 `isDevelopedMode == false` 不会弹窗（若之后开启开发者模式存在误触发风险）。
- **重试入口未统一 `runCatching` 兜底**：
  - `components/OtherUserSelectorComponent.kt:180, 187, 232` 直接调用 `onRetrySignAction(...)`，未像 `644` 行一样包 `runCatching` 并重抛 `CancellationException`。

---

## 二、应用入口与导航（R3–R4 复核记录）

### 6. [P2] Activity 重建时可能重复消费已处理的启动 Intent

- **涉及文件**：`app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/MainActivity.kt`（基线 `e2ea2a9:178-180`，R3 后 `79e27f3:30-49`）。
- **原因**：基线每次 `onCreate` 都解析启动 Intent。R3 改为队列后，新 Activity 实例仍会创建空队列并无条件执行 `enqueueExternalIntent(intent)`，未区分首次创建与恢复。队列内的事件 ID 不能跨实例识别已处理的启动请求。
- **待设备验证**：从外部打开设置并关闭提示，旋转屏幕或恢复 Activity，检查提示是否再次出现；从外部打开课程详情后旋转，检查返回栈是否重复压入详情页。
- **修复方向**：区分首次启动、状态恢复与 `onNewIntent` 收到的新请求。保存已消费标记和待处理状态，确保已完成的请求不重放、尚未处理的请求不丢失。此处与 [R3–R4 复核清单](./R3_R4_REVIEW_TODO.md) 第 1 项不同：后者是同一实例中提前出队导致跳转被取消。

---

## 三、签到流程、地图与扫码（R5–R7 复核记录，不含人脸识别）

### 7. [P1] 滑块验证码二次提交丢弃返回值，且缺少取消清理与并发重试隔离

- **基线确认**：`main` @ `1e83759`（原 5 个签到页均存在），R6.1 收敛至共享 helper 时保留。
- **当前位置**：
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/feature/sign/SignCaptchaAndLocationHelper.kt:65-91`
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/components/OtherUserSelectorComponent.kt:648-670`
- **现象与根因**：
  - `ChaoxingSigner.checkSignResult` 在服务端返回 `"validate"` / `"validate_..."` 时返回 `true` 而非抛异常。`executeSignWithCaptcha` 第 80 行调用 `signer.performSign(resolution.validate)` 后丢弃返回值并直接返回成功结果；若 `validate` 失效或服务端连续触发滑块风控，UI 会误报“签到成功”并取消勾选。
  - `executeSignWithCaptcha` 未设置 `continuation.invokeOnCancellation` 清理弹窗状态；且 `OtherUserSelectorComponent` 单行重试未在 `isSigning.value == true` 时禁用或跨行互斥，并发触发验证码时会覆盖页面单槽 `captchaValidateParams`，导致前一个协程永久挂起。
- **修复思路**：检查二次 `performSign(resolution.validate)` 返回值并在有限重试次数（如 2–3 次）后抛出 `ChaoxingSigner.CaptchaCheckException`；在 `invokeOnCancellation` 中清理弹窗状态；在 `isSigning.value == true` 时禁用单行重试并将重试/验证码入口串行化。

---

### 8. [P1] 主账号“已签到”场景下遇无效位置清空共享 `locationData` 但不中止后续代签

- **基线确认**：`main` @ `1e83759` 已存在，R5/R6.1 收敛 `hasAnySucceeded()` 与 `executeWithLocationTightening` 后语义仍未对齐。
- **当前位置**：
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/feature/sign/SignExecutionState.kt:64-78, 96-97`
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/signer/ChaoxingSignHandler.kt:417-427, 543-556`
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/feature/sign/SignCaptchaAndLocationHelper.kt:114-121`
- **现象与根因**：
  - 本人已签到后点击“为其他用户签到”进入就绪页，`initializeStatuses` 会将 `statuses[0].isSuccess` 预置为 `true`，导致 `hasAnySucceeded()` 从一开始就为 `true`。
  - 当所选位置无效且首位代签用户收紧后仍抛 `WrongPositionException(isAlreadyDisabledRandomizedLocation = true)` 时，`executeWithLocationTightening` 见 `tracker.isLocationConfirmedValid` 为 `false` 会回调清空 `locationData = null`，但 `ChaoxingSignHandler` 误判已有成功目标而继续循环，后续所有代签请求发出 `latitude=-1, longitude=-1` 的异常位置参数。
- **修复思路**：`ChaoxingSignHandler` 的位置失效中止判据改为依赖本次选点的 `tracker.isLocationConfirmedValid`（或排除预置的 `isCurrentAlreadySigned`），且需定位活动在 `locationSnapshot == null` 时提前 `checkPredictable` 拦截。

---

### 9. [P1] `BaiduMapSession` 反地理编码无请求序号防竞态、失败静默卡死“加载中...”，且未校验 `BDLocation.locType`

- **基线确认**：`main` @ `1e83759` 已存在，R6.2 抽出 `BaiduMapSession` 时沿用。
- **当前位置**：
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/feature/location/BaiduMapSession.kt:114-145, 241-251`
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/components/GetLocationComponent.kt:183-219`
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/components/FavoriteLocationSettingComponent.kt:107-180`
- **现象与根因**：
  - 快速连续点击点 A 与点 B（或自带地址的收藏点 B）时，若 A 的反地理编码晚返回，会直接覆盖 B 的地址文案，造成“B 经纬度 + A 地址”错配。
  - 反地理编码出错时仅 `Log.w` 返回，点击空地址收藏点后的 `"加载中..."` 永不恢复；且普通点击地图/拖动 Marker 未复位 `isNeedLocationDescribe = false`。
  - `onReceiveLocation` 未校验 `BDLocation.locType` 与无效坐标 `4.9E-324`（`Double.MIN_VALUE`），定位失败时会把地图移到 `(0, 0)`，在 `FavoriteLocationSettingComponent` 中甚至允许收藏 `(0, 0)` 空地址脏数据。
- **修复思路**：为反地理编码增加递增请求序号守卫与失败回调，在所有选点入口统一复位 `isNeedLocationDescribe = false`；在 `onReceiveLocation` 校验 `locType` 与合法经纬度范围后再更新图层与回调 UI。

---

### 10. [P1] 静态二维码直入遇 `QRCodeExpiredException` 无界面 500ms 无限循环刷接口

- **基线确认**：`main` @ `1e83759` 已存在。
- **当前位置**：
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/screen/QRCodeSignScreen.kt:443-445, 470, 495-513`
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/signer/ChaoxingSignHandler.kt:342-380`
- **现象与根因**：`destination.staticQRCode != null` 时不展示扫码覆盖层（用户无法取消），仍进入 `startContinuousSigning` 并在 `getFreshEnc()` 中恒定返回同一静态码；一旦服务端返回过期抛 `QRCodeExpiredException`，循环仅等待 500ms 后用完全相同的静态码无限重发请求，存在高频刷接口风控风险且 `isSigning` 永不复位。
- **修复思路**：静态码直入改走单次 `startSigning`，或在连续循环中对静态码遇 `QRCodeExpiredException` 立即中止并提示重新扫码。

---

### 11. [P1] `QRCodeScanComponent` 相册选图在主线程同步执行 `InputImage.fromFilePath`（ANR / OOM 风险）

- **基线确认**：`main` @ `1e83759` 已存在（`CameraComponent` 已在 R6.3 迁至 `Dispatchers.IO` + 降采样解码，扫码组件尚未对齐）。
- **当前位置**：`app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/components/QRCodeScanComponent.kt:149-153`。
- **现象与根因**：`PickVisualMedia` 的 `onResult` 在主线程同步调用 `InputImage.fromFilePath(appContext, uri)`，ML Kit 内部全尺寸解码并做 EXIF 拷贝，高像素相册原图易引起主线程卡顿/ANR 与 `OutOfMemoryError`。
- **修复思路**：迁至 `Dispatchers.IO` 使用 `decodePhotoBitmap(uri)?.scaleDownToMaxDimension()` 构造 `InputImage.fromBitmap(bitmap, 0)`，并在 `addOnCompleteListener` 与异常/取消路径回收 `Bitmap` 并关闭 `galleryScanner`。

---

### 12. [P2] `ChaoxingSignStatus` 二次状态迁移不清理旧字段

- **基线确认**：`main` @ `1e83759`（原 `loading()`/`success()`/`successForLate()`）已存在，R5 转为不可变数据类时保留原行为。
- **当前位置**：
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/entity/ChaoxingSignStatus.kt:27-55`
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/feature/sign/SignResultCard.kt:39-80`
- **现象与根因**：
  - 首轮失败（`isSuccess = false, error = ..., errorException = ...`）后再次点击批量主“签到”按钮时，`asLoading()` 仅设 `isLoading = true` 不清理旧字段，`SignResultCard` 仍走 `isSuccess == false` 分支展示旧错误与重试按钮而不转圈；
  - 二次迟到成功调用 `asSuccessForLate()` 未将 `isSuccess` 置回 `null` 且未清 `errorException`，导致“疑似迟到”旁误显重试按钮；`asSuccess()` 未清 `errorException` 也可能导致 `isBypassCheckingRequired` 残留；`asLoadingCleared()` 在 `isSuccess == false` 时不复位 `isLoading`。
- **修复思路**：`asLoading()` 与 `asRetrying()` 对齐清空 `isSuccess`/`error`/`errorException`；`asSuccess()` 与 `asSuccessForLate()` 显式重置无关字段（或升级为显式 sealed 状态枚举）；`asLoadingCleared()` 无条件置 `isLoading = false`。

---

### 13. [P2] `ChaoxingSignHandler` 设备码重置与会话失效落库回调未包 `runCatching`，异常可使 `isSigning` 永久卡死

- **基线确认**：`main` @ `1e83759` 已存在。
- **当前位置**：`app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/signer/ChaoxingSignHandler.kt:248-265, 297, 345-349, 382-384, 478-482, 507-509`。
- **现象与根因**：`onResetSelfDeviceCode`、`onResetOtherDeviceCode` 与失败路径的 `onMarkSessionObsoleted` 均涉及 DataStore 写盘 IO，处于 `runCatching` 之外；一旦抛非取消异常会跳过 `StatusFailed` 与 `AllFinished(false)`，导致批量流程中断或 `isSigning` 永不复位。
- **修复思路**：对上述回调统一包裹 `runCatching`（保持 `CancellationException` 传播），并在 `startSigning` / `startContinuousSigning` 外层用 `try-finally` 兜底状态复位。

---

### 14. [P2] 签到页、地图与相机其余历史交互及规范问题汇总

- **选点后无条件开签与弹窗草稿/双击问题**：
  - `screen/LocationSignScreen.kt:385-392, 434-454` 与 `screen/QRCodeSignScreen.kt:719, 766-779`：点“重新获取位置”确认后直接开签，未像 `GestureSignScreen` / `PasswordSignScreen` 使用 `pendingAutoSignAction` 区分手动改点与缺位置续签（未点签到时会空跑并误弹 `SaveFavoriteLocationDialog` 或闪开扫码页；重签改勾选后会沿用旧目标列表）。
  - `components/GetLocationComponent.kt:268-295, 301-324` & `feature/sign/SignCaptchaAndLocationHelper.kt:153-183`：确认按钮在 300ms 退场动画内无防双击守卫；手动坐标弹窗直接绑定 `clickedName`，取消不还原；编辑已选中收藏点地址后未同步刷新顶部 `clickedName`/`clickedLabel`。
- **拍照签到历史缺陷（`feature/sign/photo/PhotoSignSubViews.kt`）**：
  - `SingleSelfPhotoSignContent`（530–582 行）未迁移至 `executeSignWithCaptcha`，在 `CaptchaHandlerDialog` 回调内直接执行挂起请求导致弹窗滞留与异常双重报错，且 `stylized` Bitmap 在上传失败时漏回收；
  - `MultiUserPhotoSignContent`（236、259、294、350–387、453 行）：`bitmapList` 恒空导致多图预览为死代码；`randomizeStylizeImage` 生成的临时 Bitmap 未回收；跨批重拍后点击前批失败行重试时 `bitmapIndexList.indexOf(...)` 返回 `-1` 越界；快速减少人数重开相机时 `combinedUserList[imageIndex]` 可能越界。
- **陈旧 `isAlwaysForceSign` 捕获**：5 个签到页均在无键/少键 `remember` 中构建 `ChaoxingSignHandler` 并捕获 `isAlwaysForceSign`，切底栏修改偏好设置后切回不生效（需改用 `rememberUpdatedState`）。
- **相机拍照方向与权限体验**：
  - `components/CameraComponent.kt:472-490` 丢弃了 `ImageProxy.imageInfo.rotationDegrees`，且 `BitmapFactory.decodeByteArray` 不解析 EXIF Orientation，竖屏拍摄易出现 90°/270° 横置；
  - `QRCodeScanComponent.kt:377-388` 首次未授权即误显“相机权限已被禁止”；相机、扫码、定位三处权限被永久拒绝后均缺少跳转系统设置页入口。
- **基线 `suspend` `runCatching` 漏传 `CancellationException` 与杂项**：
  - `api/ChaoxingSignHelper.kt:142`、`api/ChaoxingCourseHelper.kt:79, 103`、`screen/QRCodeSignScreen.kt:472, 478`（含 IO 线程读 `signUserList` 且缺单飞取消）、`screen/GroupListScreen.kt:132`、`feature/sign/photo/PhotoSignSubViews.kt:133, 143, 256, 274`；
  - `api/ChaoxingSignHelper.kt:199` `resolveRedirectTarget` 读 `"endTime"`（同接口 246 行读 `"endtime"`），`components/SignOutRedirectTips.kt:70-74` 调 `resolveRedirectTarget` 未传 `isCloneSession`；
  - 克隆模式下 `CourseListScreen` 遇会话过期仍跳主账号登录页且未清理 `ChaoxingHttpClient.cloneInstance`。

---

## 四、人脸识别模块问题（单独归档，暂不修复）

> 说明：由于人脸识别功能后续可能移除或不再维护，将历次与本轮 R5–R7 审查发现的人脸识别相关问题统一单列归档于此，**当前阶段均不安排修复**。
> 历史同类项另见本文第一节第 1 项（`UserSettingsDialog` 拍照返回人脸照片区重置折叠）与第 2 项（克隆登录下 `OtherUserSelectorComponent` 人脸状态图标下标错位）。

### F1. [P1]（基线既有）上传前 `.remove()` 移除 `capturedBitmaps`，导致保存新拍人脸照片弹窗永久失效且上传失败无法重试

- **位置**：
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/feature/sign/SignFaceRecognitionHelper.kt:62-79, 130-133`
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/components/SaveFaceImagesDialog.kt:62-79`
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/utilities/FaceRecognitionData.kt:62-72`
- **现象与根因**：
  - 签到执行时 `resolveOrUploadFaceImageObjectId` 第 74 行先执行 `faceRecognitionData.capturedBitmaps.remove(phoneNumber)` 再上传云盘。签到成功后弹出 `SaveFaceImagesDialog`，点击“保存”时第 63 行读取 `faceRecognitionData.capturedBitmaps[phoneNumber]` 恒为 `null`，循环空跑不保存任何图片却清空 `newImagePhones`；若上传阶段抛网络异常，重试也会因照片已被移除而报 `"未拍摄...的人脸照片，无法上传"`。
  - 关联：`FaceRecognitionData.markFailure()` 第 69 行清除了 `faceImageObjectIds[phoneNumber]` 但未清除 `storedFaceImageObjectIds[phoneNumber]`，后续改拍新照成功后 `reportUsage` 会错把旧失败存储照片计数 `+1`。

### F2. [P2]（R6.1 抽离浮层遗留）`SignFaceCaptureOverlay` 外层 `BackHandler(isVisible)` 被内层无条件 `BackHandler` 遮蔽失效

- **位置**：
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/feature/sign/SignFaceRecognitionHelper.kt:102-119`
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/components/FaceRecognitionComponent.kt:76-78`
- **现象与根因**：R6.1 抽离 `SignFaceCaptureOverlay` 时新增了 `BackHandler(isVisible)`，但其内部组合的 `FaceRecognitionComponent` 第 76 行仍注册了无条件 `BackHandler { onCancel() }`（后注册优先）。人脸拍照完成触发签到并进入 400ms 退场动画期间，若按返回键仍会回调 `onCancel()`，把进行中的 `isSigning.value` 错置为 `false`。

### F3. [P3]（基线既有）人脸使用统计与保存弹窗的 `runCatching` 未传播 `CancellationException`

- **位置**：
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/utilities/FaceRecognitionData.kt:91-102`
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/components/SaveFaceImagesDialog.kt:71-78`
- **现象与根因**：`suspend` 协程上下文中的 `runCatching { ChaoxingFaceHelper.afterUsingFaceImage(...) }` 未判断重抛 `CancellationException`。
