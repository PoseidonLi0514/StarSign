# StarSign 已知基线缺陷清单（待统一修复）

> 记录来源：对照各阶段重构前的 `main` 基线复核发现的历史既有缺陷（R1–R2：`751cce9`；R3–R4：`e2ea2a9`）。
>
> 处理原则：按 [TODO.md](../TODO.md)“发现行为缺陷单独记录，不夹带修复”的迁移约束，本清单中的问题**不阻塞当前架构重构主线（R0–R7）**，待结构稳定后统一排期修复。  
> 注：由重构本身新引入或放大的问题不放此处，分别在 [R2_REVIEW_TODO.md](./R2_REVIEW_TODO.md) 和 [R3_R4_REVIEW_TODO.md](./R3_R4_REVIEW_TODO.md) 中追踪。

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
