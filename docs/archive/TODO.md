# StarSign 代码重构 TODO（已归档）

> **归档说明**：R0–R7 架构重构代码、单测与包名迁移（`io.starsign.app`）均已合并至 `main` 并发布 `v0.2.0`，本清单作为历史记录归档保存（原记录分支与旧包路径 `org/aquamarine5/brainspark/chaoxingsignfaker/` 按当时快照保留）。剩余已知基线缺陷统一追踪于 [docs/KNOWN_BUGS.md](../KNOWN_BUGS.md)。

**R0–R7 代码重构：Debug 编译、打包和 23 个定向测试类（84 个用例）已通过，R0 设备真机回归待做。** 当前分支 `refactor/r5-r7-layering-sign-cleanup`（基于 `main` @ `1e83759`），`main` 基线 `751cce9`，R3–R4 复核至 `79e27f3`。

开发规范见 [AGENTS.md](../../AGENTS.md)，品牌与发版见 [PACKAGING_TODO.md](./PACKAGING_TODO.md)。文末折叠保留旧专项清单，其优先级、勾选状态和构建说明不适用于本轮。

## 当前指标复核

路径相对 `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/`。按文末 `rg -c '^'` 统计手写 Kotlin 源码，含注释和空行，不含生成代码、测试和 `ref/`。

| 指标 | `main` 基线 | R0–R4 后 | R5–R7 后 | 说明 |
| --- | ---: | ---: | ---: | --- |
| `OtherUserScreen.kt` / `OtherUserSelectorComponent.kt` | 3,404 / 1,268 行 | 859 / 716 行 | 859 / 719 行 | R5 解除 `OtherUserSelectorComponent` 对 IO 线程可变结果列表的直接修改 |
| `MainActivity.kt` / `SettingScreen.kt` | 945 / 915 行 | 67 / 370 行 | 67 / 372 行 | `SettingScreen` 通过 `cloneInstanceFlow` 订阅克隆态，移除底层 Compose 状态依赖 |
| `CourseListScreen.kt` / `ChaoxingCourseEntity.kt` | 1,071 / 94 行 | 401 / 24 行 | 425 / 24 行 | R5 将登录跳转与 Toast 从 `ChaoxingCourseHelper` 收回页面处理 |
| `ChaoxingDeviceInfoHelper.kt` / `ChaoxingDeviceCatalog.kt` | 1,247 / — 行 | 1,247 / — 行 | 603 / 659 行 | R5.2 原样抽出静态机型/品牌查找表，运行时代码降至 603 行 |
| `ChaoxingSignHelper.kt` / `ChaoxingSignHandler.kt` | 463 / 665 行 | 463 / 665 行 | 278 / 575 行 | R5.3–R5.4 剥离图标/路由/Snackbar/震动，改为事件流 + 状态持有者 |
| `QRCodeSignScreen.kt` / `PhotoSignScreen.kt` / `LocationSignScreen.kt` | 1,354 / 942 / 776 行 | 1,358 / 960 / 776 行 | 794 / 220 / 456 行 | R6.1 抽出通用阶段骨架、验证码/定位收紧、人脸、拍照子视图及扫码浮层 |
| `GetLocationComponent.kt` / `FavoriteLocationSettingComponent.kt` | 862 / 587 行 | 862 / 587 行 | 586 / 324 行 | R6.2 抽出 `BaiduMapSession`/`BaiduMapHost` 与 `LocationRepository` |
| Kotlin 文件 / 总行数 | 117 / 32,720 | 166 / 34,562 | 189 / 35,102 | 全仓无超 1,000 行文件，R6.1 单阶段净减少 515 行重复签到页模板代码 |
| 超过 500 行的文件 | 19 | 16 | 16 | 均低于 1,000 行，例外与保留理由见下方 R7 说明 |
| 超过 1,000 行的文件 | 5 | 2 | **0** | 达成 R7 目标 |
| `api/`、`signer/`（及 `utilities/`、`data/`）对 UI 的直接导入/FQN | 14（+`utilities/` 2） | 14（+`utilities/` 2） | **0** | 达成 R7 目标；`api/`、`signer/` 及纯 `entity/` 均无 Compose/Navigation/Toast 导入 |
| UI 直接写 `chaoxingDataStore.updateData` | 16 个文件 / 42 行 | 13 个文件 / 19 行 | **0 个文件 / 0 行** | 达成 R7 目标；全部收口至 `data/{otheruser,settings,course,location,group}/` |

## R0–R7 验证记录

在项目根目录用 PowerShell / Git Bash 复测（先确保 `.temp/` 存在）：

```powershell
.\gradlew.bat :app:compileDebugKotlin :app:testDebugUnitTest --tests *OtherUserUiStateTest --tests *OtherUserRepositoryTest --tests *DragAutoScrollTest --tests *TagRulesTest --tests *TagChangesTest --tests *TagRepositoryTest --tests *TagFilterTest --tests *SettingsRepositoryTest --tests *SettingsCommandParserTest --tests *AppStartupTest --tests *AppExternalEventTest --tests *CourseOrderTest --tests *CourseRepositoryTest --tests *CourseNavTypesTest --tests *CourseListSaverTest --tests *CourseListControllerTest --tests *ChaoxingClientConfigTest --tests *SignDestinationMapperTest --tests *SignExecutionFlowTest --tests *LocationRepositoryTest --tests *TooltipRepositoryTest --tests *SignCaptchaAndLocationHelperTest --tests *GroupRepositoryTest :app:assembleDebug --console=plain *> .temp/r5-r7-final-verify.log
```

- 编译、D8 和 Debug 打包通过。产物：`app/build/outputs/apk/debug/StarSign-v0.1.1-arm64-v8a-debug.apk`。`0aaa9a7` 曾修复只在打包时暴露的 `return@key` 字节码错误，后续修改入口继续保留 `:app:assembleDebug` 检查。
- `app/build/test-results/testDebugUnitTest/`：**23 个测试类，84 个用例，失败 0、错误 0、跳过 0**（含 R5 新增 3 类 11 项、R6 新增 3 类 6 项、R7 新增 1 类 1 项及 `SettingsRepositoryTest` 补充 1 项）。`git diff --check` 通过。
- 下方手测表记录的是预期行为，不是设备实测结果（设备真机回归待做）。单测只使用虚构数据，不访问真实账号或外部服务。

## 基线热点与长期目标

| 热点 | 基线行数 | 基线时混在一起的职责 | 拆分阶段 |
| --- | ---: | --- | --- |
| `screen/OtherUserScreen.kt` | 3,404 | 列表、拖拽滚动、标签编辑、多层弹窗、存储读写 | R1–R2 |
| `components/OtherUserSelectorComponent.kt` | 1,268 | 标签筛选、选择状态、结果展示、图片预览 | R2、R5 |
| `MainActivity.kt` / `screen/SettingScreen.kt` | 945 / 915 | 启动分支、导航、外部事件、更新提示、偏好设置 | R3 |
| `screen/CourseListScreen.kt` | 1,071 | 加载与刷新、课表轮询、星标排序、列表和扫码入口 | R4 |
| `api/ChaoxingDeviceInfoHelper.kt` | 1,247 | 大段静态表与运行时代码共存，行数高但不宜作为首个切入点 | R5 |
| `api/ChaoxingSignHelper.kt` / `signer/ChaoxingSignHandler.kt` | 463 / 665 | 前者构造页面路由和图标，后者依赖可变 UI 列表、Snackbar 与触感反馈 | R5 |
| `screen/QRCodeSignScreen.kt` / `screen/PhotoSignScreen.kt` | 1,354 / 942 | 页面状态、弹层、相机生命周期与返回处理 | R6 |
| `components/GetLocationComponent.kt` | 862 | 地图视图、SDK 回调、位置收藏与界面交互 | R6 |

**R7 目标**：不再有超过 1,000 行的业务文件；底层反向导入 UI 和 UI 直接写存储均降为 0。检查新包、别名和间接依赖，不能靠移动目录、改名或增加一层扩展函数规避检查。

## 目标结构与迁移规则

保留单个 `:app` 模块，在现有包根下按功能逐步迁移。下列为目标职责，不要求预建空目录或为每个类创建接口。

| 位置 | 负责 | 不负责 |
| --- | --- | --- |
| `shell/`、`navigation/` | 应用装配、主题、启动、导航图及路由参数转换 | 各页的数据读写和业务规则 |
| `feature/{otheruser,settings,course,sign}/` | `Route` 接线并收集状态；`Screen`/子组件只接收只读 `UiState` 与事件回调 | 直接访问 Proto Builder、网络客户端或其他页面的顶层变量 |
| 功能内的状态持有者与纯 Kotlin 规则 | 处理事件、派生列表、管理任务；跨功能确认复用后再共享 | 持有 `Activity`、`NavController`、相机、地图或 `SnackbarHostState` |
| `data/` 及现有 `api/`、`signer/` | 按功能封装 DataStore 与外部依赖，对上返回数据或错误 | 调导航、画控件、弹提示、触发震动 |

- **状态归属**：持久化数据以 DataStore 为准；页面状态由一个状态持有者暴露只读状态流；焦点、滚动、权限请求与视图资源留在 Compose。需要跨配置变更时才用页面级 ViewModel。一次性导航和提示由 `Route` 消费，不能随重组重复触发。
- **迁移方式**：保留旧入口，先提取纯逻辑并补测试，再接入新实现，最后删除旧路径。一次只迁一个功能点，禁止新旧路径同时写入；搬文件和改行为分开提交。先用构造参数传依赖，不同时引入 DI 框架、多模块或新的 JSON 库。
- **范围限制**：不改网络协议、鉴权、设备标识处理、应用签名、包名、数据格式或外部权限；不恢复已移除的遥测和弹窗。发现行为缺陷单独记录，不夹带修复。

## 分阶段清单

复选框记录已完成的工作，设备回归另列。R3 可在 R1 后独立做；R4 依赖 R3，R5 依赖 R2 和 R3，R6 依赖 R5。R4、R6 都通过后做 R7。每次改动应能独立编译、验证和回退。

### R0 · P0 建立回归基线

- [x] 修改 Kotlin 前在 `751cce9` 编译 `:app:compileDebugKotlin` 通过（v0.1.1、JDK 21、Gradle 9.7.1）。`.temp/r0-baseline-build.log` 已有 `android.newDsl` 和旧 variant API 弃用提示，本轮仍存在。
- [ ] 用隔离的虚构数据，在基线和重构版分别执行下表，记录差异。不保存真实账号、照片或请求日志。

| 场景 | 操作与核对项 | 设备结果 |
| --- | --- | --- |
| 冷启动 | 未同意条款 → 欢迎页；已同意但无登录记录 → 登录页；初始化成功 → 主页；初始化失败 → 提示并回到登录页 | 待测 |
| 导航与恢复 | 切换底栏、进详情再返回、旋转、切后台再回来；核对当前页与返回栈。外部打开设置时检查提示次数 | 待测 |
| 空列表与标签 | 从空列表开始，给同名用户 A、B 分配不同标签；取消成员修改、用重名标签触发失败、重排和删除后重启，核对草稿及已保存关联 | 待测 |
| 拖拽与选择 | 长列表上下边缘拖拽，松手、取消或离页后检查是否停滚；重排后检查设置目标、标签筛选及本人行的选中状态 | 待测 |
| 多层弹窗与设置 | 在设置中打开删除确认再返回，检查只关顶层；保存标签后重开核对，写入失败需保留草稿。删除当前编辑目标后检查弹窗是否关闭 | 待测 |
| 相机与扫码 | 分别从照片区和用户设置打开相机，拒绝权限或取消后检查返回目标。用虚构数据测试扫码导入与取消，确认迟到结果不会覆盖新弹窗 | 待测 |
| 课程与偏好 | 课程 A、B、C 中仅 B 星标，初次列表应为 B、A、C；在 Android 12+ 切换动态取色并重启，检查开关与主题，低版本不显示开关 | 待测 |

### R1 · P0 首个小改动：提取标签规则，再拆编辑弹窗

- [x] `73c6c02`：从页面提取 `feature/otheruser/tags/TagRules.kt`。`resolveUserTags()` 按关联顺序取首个匹配目录项，跳过未知 ID，保留重复项，如 `[B, 未知, A, B] → [B, A, B]`。
- [x] `46a6803`：由 `data/otheruser/TagRepository` 和 `TagChanges` 接管标签增删、排序、关联及单用户标签替换。每次操作基于最新快照，在一次 `updateData` 中更新目录及关联。
- [x] `51e4ac4` 提取共用标签颜色约定；`cd626c2` 拆出 `TagEditorDialog`、新建表单、目录和删除确认框。成员草稿按用户 ID 保存，取消时丢弃，写入成功后才清空或关闭。

**已验证**：`TagRulesTest` 4 项、`TagChangesTest` 6 项、`TagRepositoryTest` 2 项。用临时 Proto 文件模拟已有数据，关闭重开后检查顺序、关联、无关字段及非法写入无部分结果。应用重启、取消编辑及错误提示见手测表。

### R2 · P0 拆解最大页面与选择器

- [x] `5b55001`：保留 `OtherUserScreen` 入口，拆出 `OtherUserList`、`UserSettingsDialog`、照片区、提示区和操作区。`DragAutoScroll` 在拖拽结束、取消和组件销毁时停止自动滚动。
- [x] `OtherUserStateHolder` 从 DataStore 派生只读 `OtherUserUiState`，不再维护用户与标签平行列表。`OtherUserRepository` 按稳定 ID 重排、删除；`DialogState` 保存编辑及相机返回目标，刷新时校验目标是否仍存在。
- [x] `51e4ac4` 拆出筛选栏、只读列表、结果插槽和图片预览弹窗，五个页面的六处调用传入选中项快照和回调。`34b2833` 按显示顺序派生筛选成员，保留第 0 行给本人，并统一设备徽章展示。结果卡片本身的迁移仍归 R5。

**已验证**：`OtherUserUiStateTest` 5 项、`DragAutoScrollTest` 2 项、`TagFilterTest` 3 项，覆盖同名用户、隐藏前缀、重排和删除、相机返回目标、迟到事件、滚动任务停止和筛选映射。Compose 实际渲染、手势及返回键见手测表。

### R3 · P1 拆应用入口和设置页

- [x] `2b45079`：从 `MainActivity.onCreate` 分离 `shell/StarSignApp.kt`、`shell/StarSignBottomBar.kt` 和 `navigation/AppNavHost.kt`，按三个 `GraphDestination` 拆出 `navigation/{SignNavGraph,OtherUserNavGraph,SettingNavGraph}.kt`，保持原 `@Serializable` 路由类名、参数与回退栈行为不变。
- [x] `2b45079`、`aae556e`：提取 `shell/AppStartup.kt` 启动分支判定与更新门限（保留隐私同意后再初始化百度定位/地图 SDK 顺序，使用 `rememberSaveable` 防止重组与配置变更重复检查更新）；提取 `shell/AppExternalEvent.kt` 统一接管冷启动 Intent 与 `onNewIntent` 的待处理事件队列，以参数化单次消费替代 `isAllowExternalQuerySettingTipsRequested` 全局标志。
- [x] `2b45079`：`SettingScreen` 拆出 `feature/settings/{AccountSection,UpdateSection,AppearanceAndPreferencesSection,DeveloperSection,SettingsUiState,SettingsCommandParser}.kt`；由 `data/settings/SettingsRepository.kt` 统一主题及偏好读写并通过 `shell/LocalAppPreferences.kt` 下发，移除 `DataStoreSerializer.kt` 中的全局 `isDevelopedMode` 与 `SettingScreen.kt` 中的全局 `isAlwaysForceSign`；手动/自动更新沿用 `AppUpdateManager`。

**已验证**：`SettingsRepositoryTest` 2 项、`SettingsCommandParserTest` 2 项、`AppStartupTest` 6 项、`AppExternalEventTest` 3 项，覆盖跨重开持久化与无关字段保留、4 条启动分支及隐私初始化顺序、更新检查门限、外部事件单次消费与参数校验。冷启动、底栏恢复、动态取色开关真机表现见手测表。

### R4 · P1 解耦课程列表、加载任务和实体

- [x] `79e27f3`：从 `CourseListScreen` 提取纯 Kotlin 规则 `feature/course/CourseOrder.kt` 与 `CourseGroupItem`；`CourseInfoColumnCard` 改为接收只读 `isPreferred: Boolean` 与纯点击事件回调 `onPreferredClick`，不再修改实体状态；用 `CourseOrderTest` 固定初次加载、置顶、取消星标、同优先级顺序及搜索合并分组。
- [x] `79e27f3`：拆出 `data/course/CourseRepository.kt` 与 `feature/course/CourseListController.kt`，将初次加载、下拉刷新、失败重试、课表缓存刷新、课表签到轮询（沿用 5 秒间隔 / 2 分钟上限）拆成单实例生命周期任务；`courseCacheKey` 变化或离页取消旧任务并通过代次守卫屏蔽迟到结果；同步拆分 `CourseListHeader`、`SignActivityPromptCard`、`CourseQRCodeScanOverlay`。
- [x] `79e27f3`：从 `ChaoxingCourseEntity` 移除可变 `isPreferred`、`Saver` 和 `ChaoxingCourseEntityListNavType`，分别迁移到 `feature/course/CourseUiState.kt`（`CourseListSavedStateSaver`）与 `navigation/CourseNavTypes.kt`（`CourseEntityListNavType`），通过单测验证参数往返与状态恢复后清理旧实现。

**已验证**：`CourseOrderTest` 6 项、`CourseRepositoryTest` 1 项、`CourseNavTypesTest` 2 项、`CourseListSaverTest` 2 项、`CourseListControllerTest` 6 项（均无需 Android 环境），覆盖 5 秒/2 分钟轮询上限、查到即停、连续刷新无并行轮询、`courseCacheKey` 切换与离页防迟到覆盖、失败重试、星标重排及路由/保存器往返。页面动画与真机旋转/详情返回见手测表。

### R5 · P1 消除底层对 UI 的反向依赖

- [x] `4b69934`：移除 `components/CustomizeClientCard.kt` 中的全局 `lateinit var chaoxingClientInfo`，改为 `api/ChaoxingClientConfig.kt` 只读配置提供者（默认安全回落 `ChaoxingClientInfo.XUEZAIXIDIAN`）与 `shell/AppClientConfig.kt` 原子绑定，并在 `SettingsRepository` 新增 `setCustomizedClient(...)` 收口写入；全部 `api/` 与 `UaHeaderDebugLogger.kt` 已切换至 `ChaoxingClientConfig.current`。
- [x] `4b69934`：将 `ChaoxingDeviceInfoHelper` 中的静态机型列表、Chrome 版本表与品牌规格原样迁至 `api/ChaoxingDeviceCatalog.kt`（659 行），不改动数据内容与算法，`ChaoxingDeviceInfoHelper.kt` 降至 603 行；复核 `ChaoxingSigner`、`ChaoxingHttpClient`、`ChaoxingHttpRequester`、`ChaoxingOtherUserHelper` 后确认职责内聚且无 UI 耦合，保留协议边界不做硬拆。
- [x] `4b69934`：新增 `entity/ChaoxingSignInput.kt`、`feature/sign/SignActivityIcons.kt` 与 `navigation/SignDestinationMapper.kt`；`ChaoxingSignHelper` 不再构造 Compose 图标/路由或弹 Toast，改为返回纯实体 `ChaoxingSignTarget`；五个具体 `Signer` 统一接收 `ChaoxingSignInput`（移除 `PhotoSignScreen.kt` 的 `ChaoxingPhotoActivityEntity` 类型别名）。
- [x] `4b69934`：将 `ChaoxingSignStatus` 改为纯不可变数据类，抽出 `feature/sign/SignResultCard.kt`、`signer/ChaoxingSignEvent.kt`、`feature/sign/SignExecutionState.kt` 与 `feature/sign/SignExecutionEffectHost.kt`；`ChaoxingSignHandler` 剥离 Snackbar/震动/UI 可变列表，改为发出单次消费事件；`ChaoxingHttpClient`/`ChaoxingHttpRequester`/`ChaoxingCourseHelper`/`ChaoxingCloudDriveHelper`/`ChaoxingRecommendHelper`/`ChaoxingOtherUserHelper` 全部移除 Compose 状态、Toast、导航与遗留副作用（`GetPhotoFromMediaStore` 迁至 `feature/sign/SignPhotoPicker.kt`）。

**已验证**：`ChaoxingClientConfigTest` 1 项、`SignDestinationMapperTest` 3 项、`SignExecutionFlowTest` 7 项（覆盖客户端配置默认值与只读绑定、签到目标路由映射、加载/成功/失败/取消与一次性提示单次消费）；`api/`、`signer/` 反向导入 UI 14 → 0，且不再导入 Compose、Navigation 或 Toast。

### R6 · P2 逐页收敛重复 UI，明确地图与相机生命周期

- [x] `1ba12fb`：抽出 `feature/sign/SignActivityStageScaffold.kt`（统一首次加载、失败重试、未就绪提示与顶部风险提示）、`feature/sign/SignCaptchaAndLocationHelper.kt`（滑块二次提交、定位收紧追踪、代签 `classId` 回查、选点摘要行与选点浮层）与 `feature/sign/SignFaceRecognitionHelper.kt`；按顺序完成 `GestureSignScreen`、`PasswordSignScreen`、`LocationSignScreen`、`PhotoSignScreen`（拆出 `feature/sign/photo/PhotoSignSubViews.kt`）与 `QRCodeSignScreen`（拆出 `feature/sign/qrcode/{QRCodeSignScanOverlay,QRCodeSignLocationSuffix}.kt`）迁移，各页输入控件与特化状态保持局部独立。
- [x] `1f957a3`：新增 `entity/ChaoxingLocationMappers.kt`、`data/location/LocationRepository.kt`、`data/settings/TooltipRepository.kt`、`feature/location/BaiduMapSession.kt` 与 `feature/location/BaiduMapHost.kt`；重构 `FavoriteLocationSettingDialog` 为纯只读列表 + 回调弹窗，重构 `SaveFavoriteLocationDialog`、`GetLocationComponent` 与 `FavoriteLocationSettingComponent` 复用单所有权地图会话与仓库层，同时移除 `utilities/BaiduMapExtensions.kt` 对 `components` 的反向依赖及业务写入扩展。
- [x] `1f957a3`：复核并加固 `BaiduMapSession`/`BaiduMapHost`（按 `ON_RESUME`/`ON_PAUSE` 同步生命周期、离屏按“注销定位监听 → 停定位 → 销毁 GeoCoder → 关闭定位图层 → onPause/onDestroy → 回收图标”固定顺序幂等释放，所有 SDK 回调带 `isReleased` 守卫）、`CameraComponent`（单所有权 `DisposableEffect(lifecycleOwner, isBackCamera)` 绑定/解绑、`isDisposed`/`isComponentActive` 守卫、移除主线程阻塞 `future.get()` 与 `LocalActivity.current!!`）和 `QRCodeScanComponent`（相机分析 `BarcodeScanner` 生命周期随绑定创建销毁、相册识别使用独立短生命周期实例并自动关闭、清理 `previewView.overlay`）。

**已验证**：`LocationRepositoryTest` 2 项、`TooltipRepositoryTest` 1 项、`SignCaptchaAndLocationHelperTest` 3 项（覆盖临时 Proto 跨重开读写与无关字段保留、班级选点/记忆位置回退、定位收紧与取消异常透传）；`utilities/` 反向导入清零，全仓超 1,000 行文件清零。权限拒绝、切后台、旋转及反复进出等交互表现待 R0 真机回归确认。

### R7 · P2 收尾与防回退

- [x] 迁移最后 3 处 UI 直写 DataStore：`WelcomeScreen`（接入 `SettingsRepository.setTermsAgreed`）、`GroupListScreen`（新增 `data/group/GroupRepository.kt` 并修正 `preferredGroupIds` 回到主线程更新）与 `FaceRecognitionNewFeatureTips`（接入 `TooltipRepository`）；全仓扫描确认无顶层可变全局量、无 `api/`/`signer/`/`utilities/`/`data/` 反向 FQN/别名依赖、无新增写入堆入 `utilities/`，并清理了 `ChaoxingSignHandler` 两处多余非空断言。
- [ ] 回填全量指标、例外理由与分模块评估已完成，**R0 真机手测回归待设备实测**（故本项保持未勾选）：
  - **超过 500 行文件复核（共 16 个，均低于 1,000 行）**：
    - 静态数据表例外：`api/ChaoxingDeviceCatalog.kt`（659 行，纯静态品牌与机型映射表）。
    - 底层网络/协议/签名核心类（受协议与风控稳定性边界约束，无 UI 依赖，保持内聚不强拆）：`api/ChaoxingHttpClient.kt`（752）、`signer/ChaoxingSigner.kt`（693）、`api/ChaoxingDeviceInfoHelper.kt`（603）、`api/ChaoxingOtherUserHelper.kt`（590）、`api/ChaoxingHttpRequester.kt`（578）、`signer/ChaoxingSignHandler.kt`（575）。
    - 业务入口与视图模块（均控制在 536–859 行）：`screen/OtherUserScreen.kt`（859）、`screen/QRCodeSignScreen.kt`（794）、`components/OtherUserSelectorComponent.kt`（719）、`screen/PasswordSignScreen.kt`（619）、`feature/sign/photo/PhotoSignSubViews.kt`（619）、`screen/GestureSignScreen.kt`（616）、`components/GetLocationComponent.kt`（586）、`components/CameraComponent.kt`（569）、`feature/course/CourseListController.kt`（536）。
  - **Gradle 分模块评估**：当前全仓 189 个 Kotlin 文件，单 `:app` 模块增量编译与定向单测在 1 分钟左右完成，且已通过清晰包边界（`data/`、`entity/`、`api/`、`signer/`、`feature/`、`navigation/`、`shell/`）实现 0 反向依赖与纯 JVM 单测覆盖；现阶段拆分 Gradle 多模块会增加 Protobuf/Compose 插件装配与构建维护成本，收益不足，结论为**继续保持单 `:app` 模块**。

**验收**：代码与纯逻辑指标均已达标（超 1,000 行文件 0、底层反向依赖 0、UI 直写存储 0；23 个测试类 84 项用例与 `:app:assembleDebug` 通过），仅 R0 设备手工回归尚未执行，故对应条目保持未勾选。

## 每次改动的检查清单

1. 保持 `context.chaoxingDataStore` 单一入口和 `datastore.pb` 兼容，不重编号 `app/src/main/proto/datastore.proto`，不引入 `SharedPreferences`。用旧版虚构数据验证不清库、不丢无关字段。
2. 异常用 `runCatching`，协程取消继续抛出；业务校验用 `checkPredictable` / `requirePredictable`，UI 提示复用 `toastReport` / `snackbarReport`。说明关键边界的原因，保留原有版权声明。
3. 修改代码后在仓库根目录执行 `.\gradlew.bat :app:compileDebugKotlin`；需要设备回归时用 `.\gradlew.bat assembleDebug`。新增有效测试后才定向运行，例如 `.\gradlew.bat :app:testDebugUnitTest --tests *TagRulesTest`。不跑模板测试，重定向日志和临时文件只放 `.temp/`。
4. 在上述源码包根目录复查下列结果，目录迁移后同步调整扫描范围；同时检查别名、全限定名和间接调用。记录验证结果后再勾选；若出现回归，回退该次小改动，不靠清除用户数据恢复。

```sh
# Git Bash：按行数降序排列；下两项分别检查反向导入和 UI 直接写入
rg -c '^' -g '*.kt' . | sort -t: -k2,2nr
rg -n '^import .*chaoxingsignfaker\.(screen|components|feature|navigation|shell)\.' api signer
rg -n 'chaoxingDataStore\.updateData\b' -g '*.kt' . | rg '[\\/](screen|components|feature|shell|navigation|ui)[\\/]'
```

---

## 历史专项清单（归档）

<details>
<summary>展开原第 1–11 项及其历史说明（仅供查阅，不作为本轮任务或开发规范）</summary>

# 批量代签风控修复 TODO（1~5 项）

> 来源：`docs/UNFIXED_SIGN_RISKS.md` 第 1~5 项  
> 基线分支：`custom/nopii`（commit `1fee6d9`）

## 总览与推荐执行顺序

| 编号 | 优先级 | 模块 | 核心目标 | 关联依赖 |
| --- | --- | --- | --- | --- |
| 1 | P0（高） | 定位坐标一致性与状态隔离 | 单次请求冻结唯一 `(lat, lon)`，隔离单用户收紧状态，避免共享实体污染 | 独立，可最先修复 |
| 2 | P0（高） | `userLogin4Uname.do` 设备指纹隔离 | 为每个代签用户生成/持久化一致的虚拟设备档案，修正 `app_name` 等异常字段 | 与第 4 项共用设备档案模型 |
| 4 | P1（中） | `User-Agent` 系统指纹与自定义 UA 校验 | 将 `httpAgent` 的 Android 版本/`Build.ID` 与用户设备档案对齐；修复自定义 UA 下的 `uniqueId` 与 `schild` | 依赖第 2 项的虚拟设备档案 |
| 3 | P1（中高） | `deviceCode` 生成规范与冲突隔离 | 用真实 AES-ECB-PKCS5Padding 加密虚拟 OAID 替代重复 SHA-256，处理同机导入冲突与旧版接口 | 独立 |
| 5 | P2（中） | 网络层连接池隔离与路由策略评估 | 避免多账号共享 OkHttp `ConnectionPool`，将 `ChaoxingSignRoute` 改为直连优先回退并提供日志导出 | 独立 |
| 6 | P3（低~中） | WebView 请求头分流与链路拟真 | 按接口区分 Native Dalvik UA 与 WebView UA 及配套请求头，后续按需细化 | 依赖第 2、4、5 项 |

---

## 1. [P0] 地理位置坐标一致性与共享位置状态隔离

### 现状问题
- `ChaoxingLocationSignEntity` 的 `randomizedLatitude` / `randomizedLongitude` 是无缓存 getter，单次请求多次读取产生多组不一致坐标，且顶层参数（`.toString()` 全精度）与 `locationResult`（`%.6f`）格式不统一。
- 位置签到随机 2 次、二维码签到随机 2 次、签到码/手势签到随机 3 次。
- 多人共用同一个 `ChaoxingLocationSignEntity` 实例：任意一人触发 `errorLocation` 会调用 `disableRandomizedLocation()` 污染后续所有人的偏移范围；UI 捕获 `WrongPositionException` 会直接清空共享位置。

### 涉及文件
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/entity/ChaoxingLocationSignEntity.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/signer/ChaoxingSigner.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/signer/ChaoxingLocationSigner.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/signer/ChaoxingQRCodeSigner.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/signer/ChaoxingPasswordSigner.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/signer/ChaoxingGestureSigner.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/signer/ChaoxingSignHandler.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/screen/LocationSignScreen.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/screen/QRCodeSignScreen.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/screen/PasswordSignScreen.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/screen/GestureSignScreen.kt`

### 具体任务
- [x] 在 `ChaoxingLocationSignEntity` 中新增单次请求坐标快照生成方法（例如冻结生成一组 `%.6f` 格式化后的 `(latitude, longitude)`，固定使用 `Locale.US`），避免在请求构建过程中重复读取随机属性。
- [x] 改造 `ChaoxingSigner.addLocationDataParameter` / `addLocationParameter` / `addLocationResultParameter`，改为接收已冻结的坐标快照，确保同一请求中 `latitude`、`longitude`、`location`、`locationResult` 的数值与 6 位小数格式完全一致。
- [x] 同步更新 `ChaoxingLocationSigner`、`ChaoxingQRCodeSigner`、`ChaoxingPasswordSigner`、`ChaoxingGestureSigner`（含新旧版分支），在每次 `sign(...)` 入口生成一次快照并透传至全部位置字段。
- [x] 隔离 `isRandomizationTightened` 状态：将偏移收紧状态按单次请求或按账号维度隔离（或在发起单人签到前派生独立副本），不再直接修改多人共享的 `ChaoxingLocationSignEntity` 实例。
- [x] 梳理 4 个签到页（`LocationSignScreen`、`QRCodeSignScreen`、`PasswordSignScreen`、`GestureSignScreen`）中捕获 `WrongPositionException` 时清空 `selectedLocation` / `locationData` 的逻辑，避免单个代签失败导致批量队列后续成员失去位置数据。

### 验收标准
- 抓包检查位置/二维码/签到码/手势 4 类签到请求：单次请求内所有经纬度字段数值完全相同且统一为 6 位小数；不同账号之间坐标仍保有独立随机偏移。
- 模拟单人返回 `errorLocation` 时，不影响同批其他账号的正常偏移范围与位置缓存。

---

## 2. [P0] 底层硬件设备指纹隔离（`userLogin4Uname.do`）

### 现状问题
- `ChaoxingHttpClient.getInfoWithIdentity` 在导入账号、补齐身份缓存、人脸识别刷新 `clientId` 时，都会调用 `ChaoxingDeviceInfoHelper.buildEncryptedDeviceInfo` 上报加密设备信息。
- 当前除 `model` 可被 `otherUserSession.deviceModel` 覆盖外，`android_id`、`deviceUniqueId`/`cdid`/`device_id`、`mediaDrmId`、`brand`、`board`、`hardware`、`os_ver`、`cpu_ar`、`resolution`、`dpi` 全部读取代签者本机真实值，导致多人硬件特征 100% 碰撞且品牌与机型自相矛盾。
- `app_name` 使用了 `context.packageName`（而非 `chaoxingClientInfo.packageName`）；导入阶段 `otherUserSession == null` 导致 `model` 也退回本机型号。

### 涉及文件
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/api/ChaoxingDeviceInfoHelper.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/api/ChaoxingHttpClient.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/api/ChaoxingHttpRequester.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/api/ChaoxingOtherUserHelper.kt`
- `app/src/main/proto/datastore.proto`

### 具体任务
- [x] 设计虚拟设备档案数据结构（Virtual Device Profile），与现有 `deviceModels` 品牌分组（`vivo`/`iqoo`/`huawei`/`honor`/`oppo`/`samsung`/`xiaomi`/`redmi`/`oneplus`）一一对齐，覆盖：
  - `brand`、`model`、`board`、`hardware`、`osVer`、`buildId`、`fingerprint`、`cpuAr`、`resolution`、`dpi`
  - 每账号稳定的虚拟 `androidId`（16 位十六进制）与虚拟 `mediaDrmId`（合法长度 Base64）
  - 基于该账号虚拟 `androidId` 与虚拟 `fingerprint` 计算的 `deviceUniqueId` / `cdid` / `device_id`
- [x] 决定设备档案持久化/派生策略：基于代签用户稳定标识（如 `phoneNumber` + `uniqueId`）确定性派生，或在 `datastore.proto` 的 `ChaoxingOtherUserSession` 中扩展持久化字段（兼顾旧数据平滑迁移）。
- [x] 改造 `ChaoxingDeviceInfoHelper.buildDeviceInfo` / `buildEncryptedDeviceInfo`：
  - 区分主账号与代签账号：主账号可继续使用本机信息（或按配置隔离），代签账号全量使用该用户的完整虚拟设备档案。
  - 将 `app_name` 修正为 `chaoxingClientInfo.packageName`（对齐官方包名 `com.chaoxing.mobile` 或所选预设包名）。
  - 统一 `app_ver` / `versionCode` 与 `chaoxingClientInfo` 预设版本信息的一致性，避免未装官方学习通时出现版本与 UA 不匹配。
- [x] 检查所有 `getInfoWithIdentity` / `getInfo` 调用点（含 `ChaoxingHttpClient.checkSharedEntity`、`ChaoxingOtherUserHelper` 导入流程、`ChaoxingHttpRequester.resolveOtherUserIdentity`、人脸签到 `toChaoxingHttpClient`），确保导入与代签全链路均传入目标用户的身份/设备档案，不再出现 `otherUserSession == null` 漏传。

### 验收标准
- 抓包解密（或本地日志核对）`userLogin4Uname.do` 上传的明文 JSON：不同代签用户的 `android_id`、`mediaDrmId`、`deviceUniqueId`、`brand`/`model`/`board`/`hardware`/`resolution`/`dpi` 各自独立且品牌内部自洽；同一用户多次请求保持稳定不变；`app_name` 为 `com.chaoxing.mobile`（或当前客户端预设包名）。

---

## 3. [P1] `deviceCode` 生成规范、同机碰撞与旧版接口补齐

### 现状问题
- `ChaoxingDeviceInfoHelper.randomizedDeviceCode()` 当前输出 `Base64(sha256 + sha256)`，固定 64 字节且前后 32 字节完全重复，与真实客户端用 `DEVICE_FLAG_INFO_KEY` 做 `AES/ECB/PKCS5Padding` 加密 OAID 产生的密文结构完全不符。
- 若多人曾在同一台手机导出分享链接/二维码，导入的 `dc`（源于 `getLocalMachineDeviceCode`）会直接碰撞；手动账密导入则缺失 `dc`，回退到上述重复结构随机码。
- `isOldSignVersion == true` 时，5 个 Signer 均走旧接口 `stuSignajax` 且未传 `deviceCode`。

### 涉及文件
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/api/ChaoxingDeviceInfoHelper.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/api/ChaoxingHttpClient.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/api/ChaoxingHttpRequester.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/api/ChaoxingOtherUserHelper.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/signer/ChaoxingSignHandler.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/signer/ChaoxingLocationSigner.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/signer/ChaoxingQRCodeSigner.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/signer/ChaoxingPhotoSigner.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/signer/ChaoxingPasswordSigner.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/signer/ChaoxingGestureSigner.kt`

### 具体任务
- [x] 重写 `ChaoxingDeviceInfoHelper.randomizedDeviceCode()`：生成符合真实 OAID 形态的随机虚拟 ID（如 32 位小写十六进制 / 标准 UUID 形态，过滤 `INVALID_UNIQUE_ID_REGEX`），再复用与 `getLocalMachineDeviceCode` 相同的 `AES/ECB/PKCS5Padding`（密钥 `DEVICE_FLAG_INFO_KEY`）加密并 Base64（`NO_WRAP`）编码。
- [x] 处理存量重复结构 `deviceCode` 迁移：检测已存储的 `deviceCode` 若解码后为 64 字节且前 32 字节等于后 32 字节（旧 `randomizedDeviceCode()` 特征），在加载时自动平滑替换为新格式并持久化。
- [x] 解决同机导入 `deviceCode` 碰撞：在导入代签用户（`ChaoxingOtherUserHelper`）及批量加载阶段检测是否与主账号或其他已存代签用户的 `deviceCode` 重复，冲突时自动为其分配独立的新随机 `deviceCode`（并标记 `isNotRandomizedDeviceCode = false`）。
- [x] 账密手动导入（`ChaoxingHttpClient.checkSharedEntity`）及 `ChaoxingHttpRequester.resolveDeviceCode` 统一走新版虚拟 OAID 加密逻辑，且保证首次生成后稳定持久化。
- [ ] ~~核查 5 个 Signer 的 `isOldSignVersion` 分支，确认旧版 `stuSignajax` 是否兼容携带 `deviceCode` 参数；如服务端兼容则补齐，避免旧活动降级时丢失设备码。~~（暂不处理旧版接口）

### 验收标准
- 新生成的 `randomizedDeviceCode()` 用 `DEVICE_FLAG_INFO_KEY` 做 AES-ECB-PKCS5Padding 解密后可还原出合法随机虚拟 OAID，长度与真实机 OAID 密文一致，不再出现前后 32 字节重复。
- 12 个账号（含同机导入、账密导入、存量旧数据）加载后无任何两人的 `deviceCode` 相同。

---

## 4. [P1] `User-Agent` 系统指纹匹配与自定义 UA 签名修复

### 现状问题
- 默认/预设模式下，`ChaoxingClientInfo.DEFAULT` / `XUEZAIXIDIAN` 的 `userAgentTemplate` 固定使用本机的 `systemHttpAgentTemplate()`，导致所有代签账号的 `Android <ver>` 与 `Build/<id>` 完全相同，且与随机/导入的 `deviceModel` 跨品牌错配。
- 自定义 `User-Agent` 模式（`isCustom == true`）下，`ChaoxingDeviceInfoHelper.overrideDeviceModel()` 仅替换了 `(device:...)` 和 `Build/` 前的机型名，未替换尾部 `uniqueId` 且未重算 `(schild:...)`，导致多人共用 `uniqueId` 且 `schild` 签名校验失败。
- 部分签到接口（如 `ChaoxingPhotoSigner`、`ChaoxingLocationSigner`、`ChaoxingQRCodeSigner` 旧版）在参数中传递了空的 `useragent=""`。

### 涉及文件
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/entity/ChaoxingClientInfo.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/api/ChaoxingDeviceInfoHelper.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/api/ChaoxingHttpRequester.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/api/ChaoxingHttpClient.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/signer/ChaoxingPhotoSigner.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/signer/ChaoxingLocationSigner.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/signer/ChaoxingQRCodeSigner.kt`

### 具体任务
- [x] 联动第 2 项的虚拟设备档案，为 `ChaoxingClientInfo.resolveUserAgent` 提供按用户设备档案构造 `httpAgent` 的能力：代签账号使用其档案对应的 `Android ${osVer}; ${model} Build/${buildId}`，不再全部复用本机 `systemHttpAgentTemplate()`。（同步对齐 `XUEZAIXIDIAN` 预设 `versionCode=6012` / `apiVersion=282` / `appVersionName=6.5.1`）
- [ ] ~~修复自定义 UA 模式（`isCustom == true`）的 `overrideDeviceModel` / 解析重签逻辑~~（暂不处理自定义 UA 模式）：
  - 同步替换 `Android ...; <model> Build/<id>`（或至少同步机型与系统构建号）。
  - 替换尾部 `(@Kalimdor|_...)` 后的 `uniqueId` 为当前账号的 `sessionUniqueId`。
  - 当自定义 UA 包含标准 `(schild:...) (device:...) ...` 结构时，按 `buildUserAgent` 同款 MD5 算法重算 `(schild:...)`，保证签名与替换后的 `deviceModel` / `uniqueId` 一致。
- [x] 核查并确认表单/查询参数 `useragent` 传空字符串（`ChaoxingPhotoSigner.kt:67, 86, 120`、`ChaoxingLocationSigner.kt:71`、`ChaoxingQRCodeSigner.kt:141`）是否为官方客户端真实行为；已移除新版拍照签到冗余 `useragent=""`，旧版接口分支暂不改动。

### 验收标准
- 抓包核对不同代签账号的 HTTP `User-Agent` 头：
  - 预设模式下，各账号的 `Android` 版本、`Build/` 固件号、`device` 型号与第 2 项设备档案完全一致。
  - 自定义 UA 模式下，各账号的 `uniqueId` 互不相同，且 `(schild:...)` 与当前 UA 的 `core` 段 MD5 校验通过。

---

## 5. [P2] 网络层 OkHttp 连接池隔离与路由改写策略

### 现状问题
- `ChaoxingHttpRequester.loadFromOtherSession`（以及 `ChaoxingHttpClient.checkSharedEntity`）通过 `baseClient.newBuilder()` 派生 `OkHttpClient`，OkHttp 默认会复用父客户端的 `ConnectionPool` 与 `Dispatcher`，导致短时间批量代签时不同账号的请求在同一条 TCP / HTTP/2 长连接上交替发送。
- `ChaoxingSignRoute` 对所有客户端将 `mobilelearn.chaoxing.com` 统一改写到 `data-xxt.aichaoxing.com` 并附带 `Host: mobilelearn.chaoxing.com`，使全部账号流量走同一非常规路由。

### 涉及文件
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/api/ChaoxingHttpRequester.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/api/ChaoxingHttpClient.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/api/ChaoxingOtherUserHelper.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/api/ChaoxingHttpRequesterPool.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/api/ChaoxingSignRoute.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/signer/ChaoxingSigner.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/utilities/SignRouteDebugLogger.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/screen/SettingScreen.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/MainActivity.kt`

### 具体任务
- [x] 在 `ChaoxingHttpRequester.loadFromOtherSession`、`ChaoxingHttpClient.checkSharedEntity` 以及 `ChaoxingOtherUserHelper` 两处临时客户端中，显式配置独立的 `ConnectionPool`（共享公共 `Dispatcher` 避免多余线程池开销），杜绝跨账号复用同一条 TCP / HTTP/2 连接。
- [x] 检查并补齐 `ChaoxingHttpRequesterPool` 的连接回收与临时客户端收尾清理：在池初始化变更、替换、账号失效及临时请求结束时安全调用 `connectionPool.evictAll()`（避开复用的活跃实例），防止连接泄漏。
- [x] 恢复 `ChaoxingSigner.URL_PERSIGN` 为 `mobilelearn.chaoxing.com`，将 `ChaoxingSignRoute` 改为“直连 `mobilelearn.chaoxing.com` 优先、IO 异常再回退 `data-xxt.aichaoxing.com`”，并接入详细的路由/连接池/握手/端口调试日志及设置页开发模式“导出到 Download 目录”功能（非 root 手机可直接通过 `adb pull` 读取分析）。

### 验收标准
- 批量代签后在设置页开发模式导出日志（`Download/ChaoxingSignFaker/sign_route_debug_*.log`），用 `adb pull` 核查：
  - 每个账号的 `pool` ID、`conn` ID 与本地端口 `local` 各自独立，同一账号内后续请求复用自身连接，跨账号无连接复用；
  - 正常网络下均走 `ROUTE_DIRECT_OK`（直连 `mobilelearn.chaoxing.com`），无异常回退。
- 连续执行多轮批量代签与账号重载后，观察 `POOL_EVICT` 正常触发，无连接数暴涨或资源泄漏。

---

## 6. [P3] WebView 请求头分流与后续链路拟真优化

### 现状问题
- 对照 `docs/captured_sign_fields.md` 正版实抓：正版 `mobilelearn.chaoxing.com` 的 H5 签到页面与 AJAX 接口在 WebView 内发起，使用 `Mozilla/5.0 (Linux; Android <osVer>; <model> Build/<buildId>; wv) ...` UA 并搭配 `X-Requested-With`、`Origin`、`Referer`、`Accept-Language`；当前 `ChaoxingSigner.postSignForm()` 已携带 `X-Requested-With: XMLHttpRequest` 和 `Referer`，但 `User-Agent` 仍为原生 `Dalvik/2.1.0`。
- `docs/UNFIXED_SIGN_RISKS.md` 第 6 项遗留项：代签用户跳过 `getPPTActiveInfo`、多人共用拍照/默认人脸底图、多账号集中静默重登等。

### 具体任务
- [x] 在 `ChaoxingDeviceInfoHelper` / `ChaoxingClientInfo` 中支持按账号 `VirtualDeviceProfile` 生成配套的 WebView `User-Agent`（复用同一 `core` 与 `schild`，并按账号确定性派生常见 Chrome 版本号）。
- [x] 在 `ChaoxingHttpRequester` 请求拦截器中按目标 host + path 自动分流请求头：
  - Native 接口（`sso.chaoxing.com`、`passport2.chaoxing.com`、`noteyd`/`learn`/`pan-yz`、`mobilelearn.chaoxing.com/v2/apis/...`）保持 `Dalvik/2.1.0` UA；
  - WebView 页面导航（`/newsign/preSign`、`/widget/sign/e`、`/sign/preStuSign`）切为 WebView UA，附带 `X-Requested-With: <packageName>` 与 `Accept-Language: zh-CN,zh;q=0.9,en-US;q=0.8,en;q=0.7`；
  - WebView AJAX（`/pptSign/stuSignajax`、`/pptSign/analysis`、`/pptSign/analysis2`、`/newsign/signDetail`、`/widget/sign/pcStuSignController/checkSignCode`、`/pptSign/check-face-result`）及 `captcha.chaoxing.com` 切为 WebView UA，补齐 `X-Requested-With: XMLHttpRequest`、`Origin: https://mobilelearn.chaoxing.com` 与 `Accept-Language`。
- [ ] 后续按实测日志与风控反馈评估是否补齐代签用户按需调用 `getPPTActiveInfo` 等 `docs/UNFIXED_SIGN_RISKS.md` 第 6 项细节。

---

# 上游 `1.21-signing-dev` 学习通协议大改适配 TODO（7~11 项）

> 来源：`docs/UPSTREAM_1_21_SIGNING_DIFF.md`（对比 `ref/` 的 `1.20.2` 与 `origin/1.21-signing-dev` @ `fa02189`）  
> 基线分支：`custom/nopii`（commit `18d763a`）  
> 范围约束：**仅适配定位签到、带定位的签到（扫码/手势/签到码带定位）、扫码签到**；不处理拍照签到、人脸识别、IM、UI 换肤；**完整保留**现有签到队列（`ChaoxingSignHandler`）、学在西电预设、虚拟设备隔离（`VirtualDeviceProfile`）、坐标快照（`ChaoxingLocationSnapshot`）、独立连接池/直连优先路由与扫码 `18d763a` 修复。

## 适配总览与推荐执行顺序

| 编号 | 优先级 | 模块 | 核心目标 | 关联依赖 |
| --- | --- | --- | --- | --- |
| 7 | P0（极高） | 停用 `postAnalysis` 与 `preSign`/响应兜底 | 避免废弃分析接口阻断全部新版签到，补齐 `ut=s`、`Origin: null`、验证码防循环 | 独立，可最先修复（应急必做） |
| 8 | P0（高） | `userLogin4Uname.do` 升级与 `buildSignToken` | 改为 GET `?ft=true&data=...` 与新版设备信息 JSON（**保留虚拟设备隔离**），新增 MD5 `buildSignToken`，缓存代签 `clientId` | 第 9 项强依赖 |
| 9 | P0（高） | `locationResult` 防伪签名与 4 类 Signer 参数对齐 | 接入 `cxcid`/`cxtime`/`signToken`/`encryptedDataMap`/`signConfig`，移除 `enc2`，补齐空字段与参数顺序 | 依赖第 8 项 |
| 10 | P1（中） | WebView 请求头与验证码子资源补齐 | 拦截器补动态 `sec-ch-ua*`、`Sec-Fetch-*`、`Accept`；拼图滑块图改走独立 `okHttpClient` | 独立 |
| 11 | P1（中） | `ChaoxingHttpCookieJar` 并发与域隔离修复 | 同步上游 `1.20.2` 的 `@Synchronized`、域级/host-only 分离、`data-xxt` 映射与过期过滤 | 独立 |

---

## 7. [P0] 停用废弃 `postAnalysis()` 与 `preSign` / 响应校验补齐

### 涉及文件
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/signer/ChaoxingSigner.kt`

### 具体任务
- [ ] 移除 `handlePreSignResponse` 中的 `if (!isOldSignVersion) postAnalysis()` 调用，并将 `postAnalysis` / `postAfterAnalysis` 标记 `@Deprecated`。
- [ ] 在 `buildPreSignUrl()` 中追加 `ut=s` 参数；在新版 POST `requestPreSign()` 中补充 `Origin: null` 请求头。
- [ ] 在 `addValidateQueryParameter` 中改为始终发送 `validate`（`captchaValidate.orEmpty()`），在 `checkSignResult` 中补齐“已提交非空 `validate` 仍返回 `validate`/`validate_` 时抛出 `CaptchaCheckException`”的防死循环保护。

### 验收标准
- 进入定位/扫码/手势/签到码签到页不再请求 `/pptSign/analysis` 与 `/pptSign/analysis2`，`preSign` 正常返回状态；验证码凭据被拒时不再死循环重弹。

---

## 8. [P0] `userLogin4Uname.do` 升级、`buildSignToken` 与代签 `clientId` 缓存

### 涉及文件
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/api/ChaoxingDeviceInfoHelper.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/api/ChaoxingHttpClient.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/api/ChaoxingHttpRequester.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/api/ChaoxingHttpRequesterPool.kt`

### 具体任务
- [ ] 在 `ChaoxingDeviceInfoHelper` 新增 `buildSignToken(cxcid, sc, cxtime, fields)`（key 升序拼接 + 末尾拼 `sc` + UTF-8 小写 MD5）。
- [ ] 重构 `ChaoxingDeviceInfoHelper.buildDeviceInfo` 与 `serializeDeviceInfo`（key 升序 + `\n` 结尾），对齐新版字段（`cdtype`、`brand`、`device_id`、`cdid`、`mediaDrmId=""`、`os_name`、`os_ver`、`os_lang`、`cpu_ar`、`resolution`、`board`、`hardware`、`dpi`、`oaid`、`app_name`、`app_ver`、`time_stamp`）：
  - **保留 `VirtualDeviceProfile` 隔离**：`cdtype`/`brand`/`os_ver`/`board`/`hardware`/`cpu_ar`/`resolution` 全部继续取自虚拟档案；
  - 将 `VirtualDeviceProfile.dpi`（原 `density` 浮点）换算为整型 `densityDpi` 字符串；
  - `device_id` 与 `cdid` 使用该账号独立的 `sessionUniqueId`；
  - 代签账号的 `oaid` **严禁传本机 OAID**（传 `""` 或该账号独立的虚拟 OAID）。
- [ ] 将 `ChaoxingHttpClient.getInfoWithIdentity` 对 `URL_USER_INFO` 的请求改为 `GET ?ft=true&data=<encryptedDeviceInfo>`（失败降级 `GET ?ft=true`），确保所有调用点传入该账号的 `sessionUniqueId` 与 `VirtualDeviceProfile`。
- [ ] 在 `ChaoxingHttpRequesterPool` 新增 `getCachedClient` / `cacheClient`，并在 `ChaoxingHttpRequester.toChaoxingHttpClient(context)` 接入缓存，确保每个代签账号升级获取 `clientId` 后在会话期内复用，避免队列重复打 SSO。

### 验收标准
- 主账号与代签账号调用 `getInfoWithIdentity` 均能稳定返回包含 `cid` 与 `sc` 的可解密 `clientId`；批量队列多轮签到时每个代签账号仅请求一次 `userLogin4Uname.do`；不同代签账号的设备信息明文无任何本机硬件/OAID 碰撞。

---

## 9. [P0] `locationResult` 防伪签名与 4 类 Signer 参数对齐

### 涉及文件
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/signer/ChaoxingSigner.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/signer/ChaoxingLocationSigner.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/signer/ChaoxingQRCodeSigner.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/signer/ChaoxingGestureSigner.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/signer/ChaoxingPasswordSigner.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/screen/GestureSignScreen.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/screen/PasswordSignScreen.kt`

### 具体任务
- [ ] 在 `ChaoxingSigner` 新增 `getSigningClient(context)`、`getSigningCredentials(context)`、`buildSignConfig(...)` 与 `buildLocationResult(position: ChaoxingLocationSnapshot, context: Context)`，升级 `addLocationResultParameter(position: ChaoxingLocationSnapshot?, context: Context)`：
  - 基于我方冻结的 `ChaoxingLocationSnapshot` 生成 `mockData: {"strategy":0,"probability":0}`、`locType: 161`、`cxcid`、`cxtime`、`signToken`、`encryptedDataMap`、`signConfig`，保证内外层经纬度完全一致；
  - `preSign` 403 重登时同步清空 `cachedSigningClient`。
- [ ] 在 `ChaoxingSigner` 移除 `signEnc2` 与 `addEnc2Parameter`；更新 `addFaceRecognitionParameter` 增加 `isIncludeFaceFailConfirmed`，无面容时显式填充 `currentFaceId=""`、`ifCFP="0"`、`faceEnc=""`、`faceCode=""`。
- [ ] 更新 `ChaoxingLocationSigner`：`vpProbability` 改为 `""`，移除 `enc2`，按 `... -> face空字段 -> locationResult -> faceFailConfirmed="0"` 顺序构建表单。
- [ ] 更新 `ChaoxingQRCodeSigner`：无定位时显式发 `location=""` 与 `locationResult=""`，`vpProbability` 改为 `""`，移除 `enc2`，补齐 `face空字段` + `faceEncAid=""` + `faceFailConfirmed="0"`；**保留 `18d763a` 对 `isQRCodeExpired` 与 `QRCodeSignScreen.kt` 的全部修复**。
- [ ] 更新 `ChaoxingGestureSigner` 与 `ChaoxingPasswordSigner`：`sign(...)` 新增 `context: Context`（同步更新 `GestureSignScreen`、`PasswordSignScreen` 调用点），无定位显式发 `location=""` / `locationResult=""`，移除 `enc2`，`checkSignCode` 补 `Referer`；顺手将 `ChaoxingGestureSigner.SIGN_CODE_PATTERN` 放宽为 `id="signCode"[^>]*?value="([^"]+)"`。
- [ ] 实测评估 `ChaoxingClientInfo.XUEZAIXIDIAN` 预设 UA 与新版 `locationResult` 签名的服务端兼容性（如正版学在西电已升级版本号，则同步更新 `XUEZAIXIDIAN` 版本参数）。

### 验收标准
- 抓包核对定位签到、扫码签到（有/无定位）、手势/签到码带定位签到的 `stuSignajax` 表单：不再含 `enc2`，空字段完整，`locationResult` 内外坐标、`encryptedDataMap`、`signConfig` 数值与签名全部自洽；实测主账号与代签队列签到均成功。

---

## 10. [P1] WebView 请求头增强与验证码子资源补齐

### 涉及文件
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/api/ChaoxingHttpRequester.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/components/CaptchaHandlerDialog.kt`
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/signer/ChaoxingSigner.kt`

### 具体任务
- [ ] 在 `ChaoxingHttpRequester.createIsolatedOkHttpClient` 拦截器中为 `WEBVIEW_PAGE`、`WEBVIEW_AJAX`、`WEBVIEW_SUBRESOURCE` 补齐：
  - 基于当前账号 `webViewChromeVersion` 主版本号动态生成的 `sec-ch-ua`（勿硬编码 `153`）、`sec-ch-ua-mobile: ?1`、`sec-ch-ua-platform: "Android"`；
  - 对应的 `Sec-Fetch-Site` / `Sec-Fetch-Mode` / `Sec-Fetch-Dest`（页面导航补充 `Sec-Fetch-User: ?1`、`Upgrade-Insecure-Requests: 1`、`Cache-Control: max-age=0`）与 `Accept` 头；
  - `WEBVIEW_SUBRESOURCE` 补 `X-Requested-With: <packageName>`。
- [ ] 在 `CaptchaHandlerDialog.kt` 中将 `cutoutImageUrl` 从全局 Coil `AsyncImage` 改为通过 `signer.client.okHttpClient` + `Referer` 下载为 `Bitmap`，与底图共用同一账号连接池和 WebView 请求头。
- [ ] 在 `ChaoxingSigner.checkCaptchaResult` 中移除 `_` 查询参数并对 `xPosition` 增加 `.toInt().coerceAtLeast(0)`。

### 验收标准
- 导出 `UaHeaderDebugLogger` 日志或抓包核对：`preSign`、`signDetail`、`stuSignajax`、`captcha.chaoxing.com`（含底图与滑块拼图）均携带与各账号 Chrome 版本一致的 `sec-ch-ua` 与完整 `Sec-Fetch-*` 头。

---

## 11. [P1] `ChaoxingHttpCookieJar` 并发安全与域隔离修复

### 涉及文件
- `app/src/main/java/org/aquamarine5/brainspark/chaoxingsignfaker/api/ChaoxingHttpCookieJar.kt`

### 具体任务
- [ ] 同步上游 `1.20.2` 的 `ChaoxingHttpCookieJar` 改进：为 `saveFromResponse` / `loadForRequest` 加 `@Synchronized`，分离 `.chaoxing.com` 域级登录 Cookie 与 host-only Cookie，将 `data-xxt.aichaoxing.com` 的 Cookie 映射到 `mobilelearn.chaoxing.com`，加载时按过期时间与 `matches(cookieUrl)` 过滤。

### 验收标准
- 多账号并发加载及路由回退时无 Cookie 竞态或错域发送问题。

---

## 开发与验证约束（遵循 `AGENTS.md`）

- 异常处理统一使用 `runCatching`（禁止 `try-catch`），并保持 `CancellationException` 继续向上传播。
- 前置校验使用 `checkPredictable` / `requirePredictable`，不使用标准库 `check` / `require`。
- 布尔型变量命名以 `is` 开头；不引入 `SharedPreferences`；新增代码不生成注释。
- 项目单元测试为空，不做单元测试；构建日志重定向需输出到 `%TEMP%` 等项目外目录；功能验证通过 Debug 包配合抓包工具审阅实际请求体与连接行为。

</details>
