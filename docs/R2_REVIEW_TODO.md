# R0–R2 重构复核修复 TODO

> 复核范围：分支 `refactor/r0-r2-user-ui`（基线 `main` @ `751cce9` → `HEAD` @ `6472bca`，共 9 个提交）。  
> 定位：仅追踪**本次重构新引入或放大**的问题（优先于合入 `main` 或继续推进 R3 前处理）；不改动主计划 [TODO.md](../TODO.md)。  
> 对照基线 `main` 确认原本就存在的历史缺陷已单独落盘至 [KNOWN_BUGS.md](./KNOWN_BUGS.md)，待重构主线稳定后统一修复。

---

## 优先级总览

| 编号 | 优先级 | 模块 | 问题摘要 |
| --- | --- | --- | --- |
| 1 | **P1（高）** | `TagDirectory` / `OtherUserList` | `ReorderableColumn` 异步落盘失败或并发拖拽导致视觉偏移与数据永久错位 |
| 2 | **P1（高）** | `OtherUserSelectorComponent` | 全量 `replaceSelections` 在签到进行中并发点击会覆盖 `ChaoxingSignHandler` 的取消勾选 |
| 3 | **P2（中）** | `OtherUserScreen`（扫码） | 重开扫码页残留旧错误态，迟到失败分支干扰新会话且在 IO 线程触发震动反馈 |
| 4 | **P2（中）** | `UserSettingsDialog` / `OtherUserScreen` | `schoolChoices` 缺少用户 `remember` 键；`snapshot` 与 `uiState` 双流收集存在一帧错位 |
| 5 | **P3（低）** | `otheruser` 清理与测试 | 删除用户未清连接池、链接输入未重置、保存分两事务、可见性与 `key` 统一、补仓储落盘单测 |

---

## 详细任务清单

### 1. [P1] 修复 `ReorderableColumn` 异步落盘在失败或并发拖拽时视觉与数据永久错位

- **涉及文件**：
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/feature/otheruser/tags/TagDirectory.kt:52-56, 116-127`
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/feature/otheruser/tags/TagEditorDialog.kt:78-88, 127-132`
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/feature/otheruser/OtherUserList.kt:92-98, 138-151`
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/screen/OtherUserScreen.kt:646-653`
- **根因**：
  - `sh.calvin.reorderable:3.1.0` 的 `ReorderableColumn` 通过 `remember(list, verticalSpacingPx)` 缓存 `ReorderableListState` 并固化 `onSettle`，落位后不会把 `itemOffsets` 归零，依赖 `list` 变更触发状态重建。
  - 改为异步写 DataStore 后存在 3 个问题：
    1. 写入失败时 `list` 不变，UI 永久卡在拖放后的视觉位置，与底层顺序脱节；
    2. `TagDirectory.kt:116` 的 `draggableHandle` 未传 `enabled = enabled` 且 `onSettle` 捕获的是旧 `enabled`，`isSaving == true` 期间拖拽落位被 `save()` 丢弃同样永久错位；
    3. `OtherUserScreen.kt:646-653` 的 `onMove` 无保存中保护，DataStore 写入未完成前发起二次拖拽会基于带非零偏移的旧状态与旧 `rows` 下单。
- **待办**：
  - [x] 为 `TagDirectory` 与 `OtherUserList` 的 `draggableHandle` 传入 `enabled`（保存期间禁用拖拽手柄），`onSettle` 中通过 `rememberUpdatedState` 读取最新状态。
  - [x] 为两处 `ReorderableColumn` 外层增加 `key(reorderResetVersion)`，在移动失败或被忽略时自增复位 `ReorderableListState` 视觉偏移。
  - [x] 为 `OtherUserScreen` 的用户排序保存增加保存中互斥状态，防止异步落盘窗口内并发拖拽。

---

### 2. [P1] 修复 `OtherUserSelectorComponent` 全量 `replaceSelections` 在签到进行中覆盖 `ChaoxingSignHandler` 取消勾选

- **涉及文件**：
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/screen/OtherUserSelections.kt:13-18`
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/components/OtherUserSelectorComponent.kt:534-551, 582-584`
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/feature/otheruser/selector/OtherUserSelectionList.kt:90-99`
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/feature/otheruser/selector/OtherUserTagFilterBar.kt:44-92`
  - 对照写点：`app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/signer/ChaoxingSignHandler.kt:252, 317, 348, 412, 442`
  - 下游读点：`app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/screen/QRCodeSignScreen.kt:1149-1154`
- **根因**：
  - 原 `main` 为按索引原地更新 `userSelections[i] = isChecked`；重构后基于重组捕获的旧快照 `userSelections: List<Boolean>` 拷贝修改并全量 `clear(); addAll(values)` 覆写父级 `SnapshotStateList`。
  - 复选框、行点击及标签/全选 Chip 在 `isSigning.value == true` 时未禁用，在批量签到或单人重试期间操作勾选，会把 `ChaoxingSignHandler` 刚取消勾选的其他用户刷回 `true`。
- **待办**：
  - [x] 将 `onSelectionsChange` 改为增量语义回调（按目标下标/下标集合原地更新父级 `SnapshotStateList`，初始化替换与增量勾选分离）。
  - [x] 在 `isSigning.value == true` 时禁用选择项复选框/行点击与标签筛选栏，避免签到队列执行中并发修改选中状态。

---

### 3. [P2] 修复 `OtherUserScreen` 扫码页重开残留错误态及迟到失败分支污染新会话

- **涉及文件**：
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/screen/OtherUserScreen.kt:635-641, 735-782`
- **根因**：
  - 重开 `DialogState.Scan` 时仅重置了 `isQRCodeScanPause` / `isQRCodeParsing`，未取消旧 `job`、未清空 `isQRCodeIllegal` 与 `qrcodeIllegalText`；
  - 解析/保存失败分支未检查当前是否仍在 `DialogState.Scan`，迟到失败仍会修改状态并震动；
  - `736-755` 行解析失败分支位于 `withContext(Dispatchers.IO)` 内，在非主线程直接调用了 `hapticFeedback.performHapticFeedback(...)` 并写 Compose 状态。
- **待办**：
  - [x] 打开和关闭 `DialogState.Scan` 时统一取消旧 `job` 并重置 `isQRCodeIllegal`、`qrcodeIllegalText`、`isQRCodeScanPause`、`isQRCodeParsing`。
  - [x] 将解析失败分支移出 `withContext(Dispatchers.IO)`，并在解析失败与保存失败分支均先判断当前仍处于 `DialogState.Scan` 后再更新提示态与触发震动。

---

### 4. [P2] 补齐 `UserSettingsDialog` 状态键并收敛 `OtherUserScreen` 双流收集

- **涉及文件**：
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/feature/otheruser/UserSettingsDialog.kt:87-95`
  - `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/screen/OtherUserScreen.kt:138-143, 227-235`
- **待办**：
  - [x] 将 `UserSettingsDialog.kt:87` 的 `remember { mutableStateOf<SchoolChoices?>(null) }` 补齐为 `remember(settingsPhoneNumber)`。
  - [x] 收敛 `OtherUserScreen` 中 `page.uiState` 与 `context.chaoxingDataStore.data.onEach { page.refresh(it) }` 两处独立 `collectAsState()`，避免双次重组及 `snapshot` 与 `uiState` 的一帧错位。

---

### 5. [P3] 遗留细节整理与测试补全

- **待办**：
  - [x] 删除用户后同步调用 `ChaoxingHttpRequesterPool.invalidate(id)`（`screen/OtherUserScreen.kt:300` / `data/otheruser/OtherUserRepository.kt:19-21`）。
  - [x] `DialogState.Link` 导入成功关闭时清空 `inputUrl`（`screen/OtherUserScreen.kt:135, 529`）。
  - [x] 核对 `UserSettingsDialog` 保存学校与标签（`screen/OtherUserScreen.kt:293-299`）的两次写入失败提示，按需合并或明确局部失败处理。
  - [x] 统一 `OtherUserSessionRepairDialog.kt:51`、`OtherUserInspectedFaceImageDialog.kt:52` 的可见性为 `internal fun`；为 `OtherUserTagFilterBar.kt:75` 的 `filters.forEach` 补上 `key(filter.tag.id)`。
  - [x] 补充 `OtherUserRepository` 基于临时 Proto `DataStore` 的落盘单元测试（覆盖重排、删除、提示开关持久化与无关字段保留）。

---

## 验证要求

每完成一批补修后在项目根目录执行（日志输出至 `.temp/`）：

```powershell
.\gradlew.bat :app:compileDebugKotlin :app:testDebugUnitTest --tests *OtherUserUiStateTest --tests *DragAutoScrollTest --tests *TagRulesTest --tests *TagChangesTest --tests *TagRepositoryTest --tests *OtherUserRepositoryTest --tests *TagFilterTest :app:assembleDebug --console=plain
```

- 确认编译、D8 打包与全部定向单元测试通过。
- 设备回归重点验证：标签/用户拖拽保存失败复位与保存中禁拖、批量签到期间勾选/筛选互斥、扫码失败后立即关闭再重开无残留状态。
