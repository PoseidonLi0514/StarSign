# 人脸识别模块已知缺陷（已搁置，暂不处理）

> **搁置说明**：当前环境无人脸识别签到场景与真机测试条件，且该功能后续可能精简或不再维护，因此将原 [docs/KNOWN_BUGS.md](../KNOWN_BUGS.md) 中所有人脸识别相关缺陷统一迁入本搁置清单，**当前阶段均不安排修复**。
>
> 记录来源：R1–R2 基线 `751cce9`、R5–R7 基线 `1e83759` 及 [R5–R7 复核清单](../archive/R5_R7_REVIEW_TODO.md)。

---

## 一、用户管理与代签选择器（原 `KNOWN_BUGS.md` `#1`、`#2`）

### 1. [P1] `UserSettingsDialog` 拍照返回后人脸照片区重置折叠，导致照片无法自动进入裁剪/上传且草稿丢失

- **基线确认**：`main` @ `751cce9` 已存在（原 `OtherUserScreen.kt` 1536、1871–1875、3380–3401 行）。
- **相关位置**：
  - `app/src/main/java/io/starsign/app/screen/OtherUserScreen.kt`
  - `app/src/main/java/io/starsign/app/feature/otheruser/UserSettingsDialog.kt`
  - `app/src/main/java/io/starsign/app/components/FacePhotoControlComponent.kt`
- **现象与根因**：
  - 在用户设置弹窗中展开“设置用户人脸识别照片”并点击拍照时，`dialog` 切换为 `DialogState.Camera(...)`，`UserSettingsDialog` 离开组合被销毁，其本地状态（`isFacePhotoSectionExpanded`、未保存的 `selectedTags`、`selectedFid`、`schoolChoices`）全部丢失。
  - 拍照返回 `DialogState.Settings(id)` 后弹窗重建，`isFacePhotoSectionExpanded` 默认回落为 `false`；`CollapsibleSettingsSection` 的 `AnimatedVisibility(visible = false)` 不组合 `FacePhotoControlComponent`，导致 `LaunchedEffect(pendingCapturedBitmap)` 不会执行。
  - 用户看到折叠界面误以为拍照失败而关闭弹窗时，`OtherUserScreen.kt` 的 `LaunchedEffect(dialog)` 会清空 `pendingPhoto`，照片静默丢失。
- **后续恢复修复思路**：
  - 当返回 `DialogState.Settings` 且存在匹配的 `pendingFacePhotoBitmap` 时自动展开人脸照片区（或将相机改为叠加在设置弹窗之上的独立覆盖层而不销毁 `UserSettingsDialog`，同时保留未保存的标签/学校草稿）。

---

### 2. [P1] 克隆登录场景下，`OtherUserSelectorComponent` 的人脸状态图标与用户行下标错位

- **基线确认**：`main` @ `751cce9` 已存在（原 `OtherUserSelectorComponent.kt` 633–665 行）。
- **相关位置**：
  - `app/src/main/java/io/starsign/app/components/OtherUserSelectorComponent.kt`
- **现象与根因**：
  - 按 DataStore 原始顺序 `data` 构建 `faceRecognitionData.imageIconList`；
  - 随后按 `it.phoneNumber != clonePhoneNumber` 将克隆目标置顶排序写入 `signUserList`；
  - 渲染时直接用展示下标 `i` 读取 `faceRecognitionData.imageIconList.value.getOrNull(i)`。当 `isCloneSession == true` 且克隆用户原本不在列表首位时，人脸识别照片状态图标会错挂到其他用户行上。
- **后续恢复修复思路**：
  - 先计算最终展示顺序（排序后的 `sortedSessions`），再统一生成 `signUserList` 与 `faceRecognitionData.imageIconList`（或改为按 `phoneNumber` 映射而非下标数组）。

---

## 二、人脸签到执行、拍照浮层与统计（原 `KNOWN_BUGS.md` `F1`–`F3`）

### F1. [P1]（基线既有）上传前 `.remove()` 移除 `capturedBitmaps`，导致保存新拍人脸照片弹窗永久失效且上传失败无法重试

- **相关位置**：
  - `app/src/main/java/io/starsign/app/feature/sign/SignFaceRecognitionHelper.kt`
  - `app/src/main/java/io/starsign/app/components/SaveFaceImagesDialog.kt`
  - `app/src/main/java/io/starsign/app/utilities/FaceRecognitionData.kt`
- **现象与根因**：
  - 签到执行时 `resolveOrUploadFaceImageObjectId` 先执行 `faceRecognitionData.capturedBitmaps.remove(phoneNumber)` 再上传云盘。签到成功后弹出 `SaveFaceImagesDialog`，点击“保存”时读取 `faceRecognitionData.capturedBitmaps[phoneNumber]` 恒为 `null`，循环空跑不保存任何图片却清空 `newImagePhones`；若上传阶段抛网络异常，重试也会因照片已被移除而报 `"未拍摄...的人脸照片，无法上传"`。
  - 关联：`FaceRecognitionData.markFailure()` 清除了 `faceImageObjectIds[phoneNumber]` 但未清除 `storedFaceImageObjectIds[phoneNumber]`，后续改拍新照成功后 `reportUsage` 会错把旧失败存储照片计数 `+1`。

---

### F2. [P2]（R6.1 抽离浮层遗留）`SignFaceCaptureOverlay` 外层 `BackHandler(isVisible)` 被内层无条件 `BackHandler` 遮蔽失效

- **相关位置**：
  - `app/src/main/java/io/starsign/app/feature/sign/SignFaceRecognitionHelper.kt`
  - `app/src/main/java/io/starsign/app/components/FaceRecognitionComponent.kt`
- **现象与根因**：
  - R6.1 抽离 `SignFaceCaptureOverlay` 时新增了 `BackHandler(isVisible)`，但其内部组合的 `FaceRecognitionComponent` 仍注册了无条件 `BackHandler { onCancel() }`（后注册优先）。人脸拍照完成触发签到并进入 400ms 退场动画期间，若按返回键仍会回调 `onCancel()`，把进行中的 `isSigning.value` 错置为 `false`。

---

### F3. [P3]（基线既有）人脸使用统计与保存弹窗的 `runCatching` 未传播 `CancellationException`

- **相关位置**：
  - `app/src/main/java/io/starsign/app/utilities/FaceRecognitionData.kt`
  - `app/src/main/java/io/starsign/app/components/SaveFaceImagesDialog.kt`
- **现象与根因**：
  - `suspend` 协程上下文中的 `runCatching { ChaoxingFaceHelper.afterUsingFaceImage(...) }` 未判断重抛 `CancellationException`。
