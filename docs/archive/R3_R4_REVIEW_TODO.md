# R3–R4 重构复核修复 TODO

> 复核范围：`refactor/r3-r4-shell-settings-course`，基线 `main` @ `e2ea2a9`。R3：`2b45079`、`aae556e`；R4：`79e27f3`。下文行号以 `79e27f3` 为准，源码路径相对历史目录 `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/`（后已迁至 `app/src/main/java/io/starsign/app/`）。
>
> 本清单追踪重构新引入或放大的问题。Activity 重建时重放启动 Intent 是基线既有问题，单列于 [KNOWN_BUGS.md](../KNOWN_BUGS.md) 第 6 项，不计入下表。不改动主计划 [TODO.md](./TODO.md)。

**结论：已按精简方案完成 #1–#4、#6–#8 的源码修复与回归单测；#5 判定为过度修复（在不可取消阻塞请求外加锁会引入队头阻塞），明确不修。** 导航图拆分、偏好集中读写、课程排序规则提取和实体解耦方向合理。主要风险在于 Compose 重建时状态的保存周期不同，以及课程加载、刷新和轮询之间的执行顺序变化。

## 优先级总览

| 编号 | 优先级 | 阶段 | 问题 | 状态 |
| --- | --- | --- | --- | --- |
| 1 | **P1** | R3 | 外部事件提前出队，可能取消自身跳转 | 已修 + 单测（待设备回归） |
| 2 | **P1** | R3 | 旋转后自动更新请求或弹窗丢失，包括强制更新 | 已修（轻量 `rememberSaveable`）+ 单测（待设备回归） |
| 3 | **P1** | R4 | 下拉刷新后原有轮询不再继续 | 已修 + 单测 |
| 4 | P2 | R4 | 首次轮询使用空课程列表，可能漏掉部分活动 | 已修 + 单测 |
| 5 | ~~P2~~ | R4 | 取消 Job 后阻塞中的检查仍可能与新检查并行 | **不修（过度修复，保留代次守卫）** |
| 6 | P3（原 P2） | R4 | 快速点击两次星标变成两次添加 | 已修（1 行移入锁内）+ 单测 |
| 7 | P3（原 P2） | R4 | 恢复缓存后星标与课程顺序不一致 | 已修（3 行条件重排）+ 单测 |
| 8 | P2 | R4 | 扫码成功后的退出动画期间可能重复处理结果 | 已修（待设备回归） |

## 详细任务清单

### 1. [P1] 外部事件在跳转完成前出队

- **位置**：`shell/StarSignApp.kt:295-332`、`shell/AppExternalEvent.kt:138-173`、`MainActivity.kt:47-50`。
- **原因**：`LaunchedEffect(nextEvent?.id, startDestination)` 开始时就调用 `onConsumeExternalEvent(event.id)`。队首变为下一条或 `null`，重组会取消旧 Effect。若目标解析正在挂起，例如等待补查课程名，就可能出现事件已出队但页面未跳转。基线已有提前清空请求的隐患，R3 的队列仍未隔离处理中的事件与消费时机。
- [x] 让队首事件在处理期间保持稳定，成功跳转或明确拒绝、失败后再出队；协程取消继续向上传播，不把取消当作处理完成（已在 `shell/AppExternalEvent.kt` 抽出 `handleExternalEvent` 并接入 `shell/StarSignApp.kt`）。
- [ ] **验收**：已在 `AppExternalEventTest` 覆盖挂起解析中追加第二条事件按序处理、挂起期取消不出队及失败事件不阻塞下一条（+3 项单测）；真机外部 Intent 跳转待设备回归。

### 2. [P1] 自动更新标记与请求、弹窗的生命周期不一致

- **位置**：`shell/StarSignApp.kt:103-108, 124-133, 171-176`、`components/AppUpdateDialog.kt:127-135`。
- **原因**：请求开始前就把 `rememberSaveable` 的 `hasCheckedAutoUpdate` 置为 `true`，但 `pendingAutoUpdate` 仅用 `remember`。旋转会取消旧请求或清空待展示结果，重建后检查标记仍为 `true`，无法重新获取结果。原版两个状态都会重置，虽可能重复检查，但不会仅恢复检查标记。
- [x] 统一管理检查完成态与待展示结果：采用轻量 `StartupAutoUpdateState` + `StartupAutoUpdateStateSaver`（`shell/AppStartup.kt`）在 `rememberSaveable` 中成对保存，不引入重型 ViewModel；仅在检查正常完成后置 `isCheckCompleted = true`，请求中被旋转取消时保持 `false` 以便重建后恢复检查。
- [ ] **验收**：已在 `AppStartupTest` 覆盖强更待展示、主动关闭及损坏数据回退的 Saver 往返；请求中/普通弹窗/强更弹窗旋转表现待设备回归。

### 3. [P1] 下拉刷新会终止本轮课表轮询

- **位置**：`feature/course/CourseListController.kt:123-185, 365-375, 424-450`。
- **原因**：`refresh()` 取消 `lessonPollJob` 后仅立即检查一次。结果为空或刷新失败时都不会恢复原轮询；基线的下拉刷新不会终止原轮询。当前重试路径在检查为空时又会启动轮询，两个入口行为不同。
- **复现**：初次检查为空，在下一次等待期间刷新，第二次检查也为空，模拟第三次才出现活动。释放等待后总检查次数仍为 2，未出现第三次检查。
- [x] 统一刷新、重试和轮询的调度：在 `CourseListController` 中记录会话级 `lessonPollDeadlineMs`，刷新空结果或失败且未超原截止时间时按剩余窗口继续轮询（等待 `pollInterval` 后再查），查到活动/超限/离页时清零，连续刷新不延长原有时限。
- [x] **验收**：`CourseListControllerTest.refreshResumesPollingWithinOriginalDeadlineOnEmptyOrFailureWithoutExtendingTimeout` 及既有轮询/离页单测通过。

### 4. [P2] 首次轮询早于课程加载完成

- **位置**：`feature/course/CourseListController.kt:110-116, 429-440`、`api/ChaoxingLessonHelper.kt:218-238`。
- **原因**：无缓存时初次加载与轮询并发启动。已有 `classId` 的课表项可直接检查，缺少 `classId` 的项需用课程列表按名称匹配。首次检查如果已有部分结果，就会提前停止，不再补查其余项。原版在初次加载结束后才启动轮询。
- **复现**：阻塞初次加载，模拟空课程列表只能返回活动 1、完整列表可返回活动 1 和 2。最终加载了 2 门课，但唯一一次检查收到的是空列表，界面只有活动 1。
- [x] 无缓存时让首次课表轮询在初次课程加载完成后启动，与 `retryInitialLoad()` 共享同一 `launchCourseLoad` 出口；有缓存时直接基于缓存启动轮询。
- [x] **验收**：`CourseListControllerTest.initialPollWaitsForCourseLoadWithoutCacheSoNameMatchedLessonsAreNotMissed` 通过。

### 5. [不修] 取消 Job 不代表阻塞中的检查已经结束

- **位置**：`feature/course/CourseListController.kt:127-159, 424-458`、`api/ChaoxingActivityHelper.kt:45-57`。
- **裁定**：**不作为 R4 补修项（过度修复）**。基线原本即允许轮询与刷新并发；R4 已通过 `sessionEpoch` + `lessonPollGeneration` 防止旧结果覆写新状态。由于 `ChaoxingActivityHelper` 底层是不可协作取消的同步 `OkHttp Call.execute()`，在控制器层加 `Mutex` 串行化反而会在旧请求弱网超时时**队头阻塞**用户的下拉刷新与账号切换。若未来需要中止在途请求，应在网络层为 OkHttp `Call` 绑定 `invokeOnCompletion { call.cancel() }`。

### 6. [P3] 星标写入已串行，但操作方向仍来自旧快照

- **位置**：`feature/course/CourseListController.kt:214-260`。
- **原因**：`shouldStar = !group.isPreferred` 在获取 `preferredWriteMutex` 之前计算。第一次写入尚未完成时，第二次点击拿到相同的 `group`，两次操作都会添加星标。
- **复现**：阻塞第一次写入，连续点击同一未星标课程两次后释放。记录为 `[add, add]`，最终仍有星标。
- [x] 将 `shouldStar` 计算移入 `preferredWriteMutex.withLock` 内，基于 `_uiState.value.preferredClassIds` 决定操作方向（不额外引入每组禁用 UI 状态）。
- [x] **验收**：`CourseListControllerTest.rapidDoubleTapTogglePreferredComputesDirectionInsideMutex` 通过（含合并班级连续两次点击恢复初始态）。

### 7. [P3] 恢复缓存时只同步星标集合，未同步排序

- **位置**：`feature/course/CourseListController.kt:97-109, 290-310`。
- **原因**：`startPreferencesSync()` 读到最新 `preferredClassIds` 后只替换集合，未重排 `courses`，随后将不一致的状态再次保存。
- **复现**：恢复缓存 `[A, B]`，最新偏好仅 B 星标。B 的星标已亮，顺序仍为 `[A, B]`，预期为 `[B, A]`。
- [x] `startPreferencesSync()` 检测到持久化星标集合与缓存快照不一致时，使用 `CourseOrder.orderInitialCourses` 稳定重排课程并同步保存快照；集合未变化时保留原有同优先级顺序。
- [x] **验收**：`CourseListControllerTest.restoringCachedCoursesReordersOnlyWhenPersistedPreferredSetChanges` 通过。

### 8. [P2] 扫码退出动画期间过早解除暂停

- **位置**：`feature/course/CourseQRCodeScanOverlay.kt:55-86, 99-102`、`components/QRCodeScanComponent.kt:199-216`。
- **原因**：成功关闭后 `LaunchedEffect(isVisible)` 将暂停状态重置为 `false`，但 `AnimatedVisibility` 的 400 ms 退出动画期间，相机组件可能尚未销毁，仍能交付识别结果。原版成功路径会保持暂停直至组件离开。
- [x] 改为隐藏/关闭期间保持 `isQRCodeScanPause = true`，仅在打开（`isVisible == true`）时复位，同时通过 `scanSessionId` + `resolveJob` 取消与可见态守卫拦截退出动画期间及关闭后迟到的识别回调。
- [ ] **验收**：待设备回归验证退出动画期间连续扫同码不重复跳转、关闭后迟到回调不触发跳转及重开正常扫描。

## 验证记录与后续要求

| 项目 | 补修后验证结果 |
| --- | --- |
| `:app:compileDebugKotlin`、`:app:assembleDebug`、`git diff --check` | 通过（0 编译警告，日志见 `.temp/r3-r4-review-fix.log`） |
| R3 定向单测 | 4 类、17 项全部通过（原 13 项 + 新增 4 项） |
| R4 定向单测 | 5 类、21 项全部通过（原 17 项 + 新增 4 项） |
| Android 设备回归 | 未执行；#1、#2、#8 及 `CourseNavTypes` 导航往返待真机回归 |

在项目根目录复跑本次编译、打包与定向测试：

```powershell
.\gradlew.bat :app:compileDebugKotlin :app:testDebugUnitTest --tests *SettingsRepositoryTest --tests *SettingsCommandParserTest --tests *AppStartupTest --tests *AppExternalEventTest --tests *CourseOrderTest --tests *CourseRepositoryTest --tests *CourseNavTypesTest --tests *CourseListSaverTest --tests *CourseListControllerTest :app:assembleDebug --rerun --console=plain *> .temp\r3-r4-review-fix.log
```

`CourseNavTypesTest` 当前只覆盖 JSON 编解码，不等于验证了 Android `Uri`、`Bundle` 和实际导航往返；设备回归需检查带特殊字符的课程名、详情返回、旋转恢复及外部 Intent / 扫码场景。
