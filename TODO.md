# StarSign 寝室同步（Dorm Group）Review 缺陷修复 TODO

> 分支：`fix/dorm-sync-review`（基于 `feat/dorm-sync` `f7f8907`）  
> 目标：系统修复 `feat/dorm-sync` 全栈 Code Review 发现的 P0 / P1 / P2 / P3 问题，并补齐服务端与客户端回归测试。  
> 约定：每完成一个 Batch 运行对应编译与定向测试，确认通过后按需本地 `git commit`（严禁误提交 `server/dorm-sync/__pycache__/` 或 `.temp/`）。

---

## Batch 1：协调服务端安全、可用性与协议状态机修复（`server/dorm-sync/`）

### 1.1 TLS 异步握手、HTTP/1.1 连接超时、并发上限与 Request Desync 防护（P0 #3 / P1 #5 / P2 #16）
- [x] **TLS 握手脱离主 `accept()` 线程**（`server/dorm-sync/dorm_server.py:2205-2210, 1907-1928`）
  - 将 `ssl_ctx.wrap_socket(httpd.socket, server_side=True, do_handshake_on_connect=False)`，并在工作线程内对客户端连接先 `settimeout(15)` 再调用 `do_handshake()`，捕获 `ssl.SSLError` / `TimeoutError` / `OSError` 安全关闭连接。
  - 配置 `ssl.OP_NO_COMPRESSION` 与现代 TLS 1.2+ 套件（禁用弱套件）。
- [x] **HTTP/1.1 超时、并发上限、Chunked/413 流安全与优雅退出**（`dorm_server.py:1907-1961, 2181-2225`）
  - `DormRequestHandler` 设置 `timeout = 15`，覆写 `version_string()` 隐藏 Python 版本；移除无用 `do_PUT` / `do_DELETE` 或对不支持方法统一返回 JSON `405`。
  - `DormHttpServer` 引入并发信号量/有界工作线程上限（如 `max_workers = 64`、`request_queue_size = 64`）；`daemon_threads = False`，`_shutdown` 幂等防重入，退出前等待在途请求完成并执行 `PRAGMA wal_checkpoint(TRUNCATE)`。
  - `_read_json_body()` 显式拒绝 `Transfer-Encoding` 请求头与重复 `Content-Length`，仅允许纯 ASCII 数字 `Content-Length`；校验 `len(raw) == content_length`；触发 `413` / `400 INVALID_LENGTH` 时设置 `self.close_connection = True` 并下发 `Connection: close` 防止 Keep-Alive 请求走私。

### 1.2 严格输入校验、P-256 公钥/密文格式校验与鉴权加固（P1 #6 / P1 #7 / P3）
- [x] **修复 4 处类型混淆导致的 HTTP 500 / 客户端解析崩溃**（`dorm_server.py:374-378, 517-525, 1000, 1207, 1968-1969, 2104, 2117`）
  - `authenticate()` 先走 `_clean_text(..., required=False)` 类型校验，禁止对非 `str` 直接调 `.strip()`。
  - `create_lobby()` 对 `ttl_minutes` 先 `_clean_int(ttl_minutes, "ttlMinutes", 1, 5)` 再判 `in ALLOWED_LOBBY_TTL_MINUTES`（拦截 `[1]` 500、`true`、`3.0` 写出 float 时间戳）。
  - `_check_app_token_and_rate()` 改用 `hmac.compare_digest(provided.encode("utf-8"), expected.encode("utf-8"))` 避免非 ASCII 头触发 `TypeError` 500。
  - `vote_join_request()` 的 `APPROVE` 分支使用 `_clean_int(key_version, "keyVersion", 1, MAX_KEY_VERSION)`。
  - 新增 `_clean_bool()` 严格校验 `isLocked` / `hasFacePhotos` / `isManualUpdate`；`lobby_code` 改用 `re.fullmatch(r"[0-9]{6}", lobby_code)`；文本字段剔除 ASCII 控制字符。
- [x] **严格校验 E2EE 公钥与密文字节格式、收紧鉴权**（`dorm_server.py:38, 139-156, 330-386, 1966-1970, 2195-2196`）
  - 校验 `publicKeyB64` 与信封 `ephemeralPublicKeyB64` 为合法 Base64 且匹配标准 91 字节 P-256 uncompressed X.509 SPKI 头（`3059301306072a8648ce3d020106082a8648ce3d03010703420004` + 非全零坐标）；校验 `ivB64` 严格 12 字节、信封 `ciphertextB64` 严格 48 字节、payload `ciphertextB64` 为合法 Base64 且 `>= 17` 字节。
  - 统一 `authenticate()` 401 错误文案避免 `member_id` 存在性枚举；强制 `X-Member-Secret` 最小长度（如 `>= 16` 字符）并支持加随机盐哈希存储（兼容旧 64 hex）；`DORM_APP_TOKEN` 默认 Fail-Closed（空时除非显式 `DORM_ALLOW_NO_APP_TOKEN=true` 否则拒绝启动）。

### 1.3 核心状态机与 `rotate_room_key` 权限/并发漏洞修复（P0 #4 / P1 #8 / P2 #15）
- [x] **加固 `rotate_room_key()`**（`dorm_server.py:1469-1578, 2115, 2166`）
  - 强制校验 `member["needs_key_rotation"] == 1`；强制校验 `new_version <= MAX_KEY_VERSION` 防止 `1_000_001` 变砖。
  - **禁止成员代写他人 `member_payloads`**：`reencryptedPayloads` 仅允许包含调用者本人 `identity["member_id"]`（其余成员保留既有记录并在各自客户端同步新密钥后自行重传），彻底消除恶意室友篡改他人密文与合法并发 Lost Update。
- [x] **修复 `vote_join_request()` 锁门绕过与取消回滚**（`dorm_server.py:945-1126, 1220-1224`）
  - `APPROVE` 分支校验 `if voter["is_locked"]: raise ApiError(409, "DORM_LOCKED", ...)`。
  - `APPLICANT_ALREADY_IN_DORM` 分支先提交 `status = 'CANCELLED'`（退出 `with self._conn:` 事务块或先显式 `commit()`），再 `raise ApiError(409, ...)`，防止 SQLite 自动回滚导致僵尸申请。
- [x] **修复其余状态机边界**（`dorm_server.py:378-385, 621-638, 666-675, 1185-1232, 1236-1467, 1882-1892`）
  - `leave_or_cancel_lobby()` 在 `dorm is None` 时返回 `self._build_state_for_member_locked(identity["member_id"], ts)`（修复并发封口返回裸 `{"status": "NONE"}` 导致前后端脱节）。
  - `authenticate()` 检查公钥锁定时同时检查 `join_requests(status='PENDING')`；`seal_lobby()` 支持校验 `expectedMemberPublicKeys`（绑定成员公钥防“退大厅换公钥重进” TOCTOU）。
  - `create_kick_proposal()` 禁止 2 人寝室发起踢人投票（返回 `409 TWO_MEMBER_DORM_USE_LEAVE`）；`_remove_member_internal_locked()` 成员离群后重算同寝室其余 `PENDING` 踢人提案。
  - `update_settings()` 下调 `maxMembers` 至 `<= active_count` 时自动锁定并撤销有效邀请码；为 `dormName` / `maxMembers` 变更追加审计事件。
  - `join_requests` 增加 `notified_at_ms` 列（引入 `PRAGMA user_version` 迁移），`recentRejected` 仅提示一次后标记已读。

### 1.4 抗滥用限流、SQLite 性能/信封清理与运维加固（P1 #9 / P1 #10 / P2 #16）
- [x] **补齐限流与抗滥用配额**（`dorm_server.py:85-114, 560-567, 877-920, 1680-1720, 2021-2050`）
  - `POST /v1/dorms/invites/apply` 补齐 `code_fail_limiter` 校验与失败记录；先校验码/参数再注册身份，避免失败探测污染 `identities` 表。
  - `join_lobby()` 先查 `_ensure_not_in_other_dorm_locked` 再查 `lobby_code`（消除 409/404 存在性预言机）。
  - 限制单寝室同时 `PENDING` 入寝申请上限（如 20 条）与单 IP 建大厅/注册速率；`get_my_state` 待审列表加 `LIMIT`。
  - 修复 `SlidingWindowRateLimiter` 内存泄漏（`is_blocked` 改 `.get(key)`，空队列删除 key，设 `max_keys` 上限防 OOM）；新增 `DORM_TRUSTED_PROXIES` 白名单支持反代部署。
- [x] **SQLite 并发索引与历史信封清理**（`dorm_server.py:162-170, 190-326, 412-437, 985-988, 1091, 1564-1571`）
  - 设置 `PRAGMA busy_timeout=5000`、`PRAGMA synchronous=NORMAL`；补充 `(status, lobby_expires_at_ms)` 与 `(status, expires_at_ms)` 索引；节流只读接口触发的全局清理扫描。
  - `EXPIRED` 与 `APPROVED` 状态的 `join_requests` 自动清空对应 `join_votes` 密文字段；定期物理清理超期已撤销/过期邀请码与终结记录。
- [x] **systemd 服务与部署文档加固**（`server/dorm-sync/starsign-dorm-sync.service`、`server/dorm-sync/README.md`）
  - 服务单元配置专用低权用户 `User=starsign-dorm`、`Group=starsign-dorm`、`UMask=0077`、`ProtectHome=true`、`PrivateDevices=true`、`CapabilityBoundingSet=`、`RestrictAddressFamilies=AF_INET AF_INET6`、`MemoryMax=256M`、`TasksMax=128`。
  - `README.md` 补充用户创建、目录授权、SQLite WAL 在线安全备份（`sqlite3 ... ".backup ..."`）与反向代理配置说明。

---

## Batch 2：Android 加密原语、网络客户端、账号池同步引擎与核心仓库修复（`data/dorm/` & `ChaoxingOtherUserHelper`）

### 2.1 网络安全、协议常量与加密校验（P1 #7 / P1 #11 / P2 #17 / P3）
- [x] **加固 `DormApiClient.kt`**（`app/src/main/java/io/starsign/app/data/dorm/DormApiClient.kt:62-65, 226-306`）
  - 显式 `.followRedirects(false).followSslRedirects(false)` 防止 3xx 重定向泄漏 `X-App-Token` / `X-Member-Secret`。
  - 校验端点必须为 HTTPS（单元测试可通过构造参数放行本地环回 HTTP）；区分“未配置服务端”与“证书/地址配置非法”错误；使用 `HttpUrl.Builder().addPathSegment(...)` 组装路径防路径注入。
  - 引入应用级共享单例（如 `DormRepositoryProvider`），避免切换 Tab 重建泄漏 `OkHttpClient`，避免主线程组合阶段同步解析 X.509 证书。
- [x] **完善 `DormCrypto.kt` 与 `DormModels.kt`**（`DormCrypto.kt:65-70, 195-210`、`DormModels.kt:10-57, 254-258`）
  - `DormCrypto` 校验解码公钥确为 `ECPublicKey` 且属于 `secp256r1` 曲线，`decodeRoomKey` 改用 `checkPredictable`/`requirePredictable`。
  - `DormModels.kt` 收敛协议状态/角色/投票/错误码常量；统一 `INVITE_TTL_OPTIONS = listOf(10, 15, 30, 60)` 与含 `2` 人的 `MEMBER_PRESETS`；`SealLobbyRequest` 增加 `expectedMemberPublicKeys: Map<String, String>`；`DormRules.parseInviteInput` 改为严格 URL 字符集正则匹配，不再受 `）`/`」`/`!` 等中文标点截断干扰。

### 2.2 修复室友同步引擎三大 Bug 与防劫持/误删（P0 #2 / P0 #4 / P1 #7）
- [x] **修复 `ChaoxingOtherUserHelper.saveOtherUser`**（`app/src/main/java/io/starsign/app/api/ChaoxingOtherUserHelper.kt:329-362, 466-516`）
  - 重登更新 `existedSession` 时显式调用 `.setIsObsoleteSession(false)`。
  - 当 `existedSession.isObsoleteSession || existedSession.cookiesCount == 0` 时，即使密码一致也不走短路抛 `AlreadyExistedOtherUserException`，而是继续走重登刷新 cookies。
- [x] **修复 `DormAccountSyncEngine.kt` 与 `datastore.proto`**（`DormAccountSyncEngine.kt:49-212, 264-338`、`app/src/main/proto/datastore.proto`）
  - `DormLocalState` 新增 `map<string, string> syncedMemberPhones = 26;` 精确记录 `memberId -> phoneNumber`。
  - `removeDepartedDormMembers` 改为仅按**已不在服务端当前 `dorm.members` 中的 `memberId`** 精准清理，绝不误删因单次解密失败或旧 `keyVersion` 尚未重传的在群室友。
  - 同步前校验 `DormCrypto.maskPhoneNumber(payload.phoneNumber) == roommate.maskedPhone`（防止恶意成员填报他人手机号劫持本地已有手动账号）。
  - 调用 `saveOtherUser` **之前**，对已存在室友先按最新 `payload.faceObjectIds` 裁剪失效旧人脸配置，确保更换人脸时 `MAX_FACE_IMAGES` 配额正常下载新图。
  - `markUserAsDormSynced` 在确认重登/本地有效后确保 `isObsoleteSession = false`。

### 2.3 修复 `DormRepository.kt` 核心状态机、轮换与隐私边界（P0 #1 / P0 #4 / P1 #11 / P1 #12 / P1 #13 / P2 #14）
- [x] **修复 `finalKey == null` 污染本地 `keyVersion` 的 Critical Bug**（`DormRepository.kt:540-560, 632-642`）
  - 仅在 `finalKey != null` 时写入 `keyVersion` 和 `roomKeyB64`；若 `finalKey == null` 且服务端 `keyVersion` 变更，清空本地 `roomKeyB64` 并重置 `keyVersion = 0`。
- [x] **修复 `ensureLocalIdentity()` 未登录提前固化空人脸偏好**（`DormRepository.kt:70-89`）
  - 仅当 `loginPhone.isNotBlank()` 时才执行默认人脸偏好初始化（设置 `isFacePreferenceInitialized = true`）。
- [x] **适配安全密钥轮换与成员自重传**（`DormRepository.kt:495-538, 660-740`）
  - `tryRotateRoomKey` 仅重加密上传**本人**密文（仅当 `!isAccountMismatch && !isLocalProfileDirty && isLocalAccountReadyForDorm()`），不代写他人密文；且严格传播 `CancellationException`（修复 `L731-739` `.getOrNull()` 吞取消异常）。
  - 在 `handleRemoteState` 中，若本人已有服务端密文但 `myRemoteMember.payload.keyVersion != dorm.keyVersion`，在 `!isAccountMismatch && !isLocalProfileDirty && isLocalAccountReadyForDorm()` 时自动用新密钥重加密上传未变更的本人账号（若 `isLocalProfileDirty == true` 则保留脏标等待用户确认，遵守不静默上传新密码约定）。
- [x] **其余状态机与安全加固**（`DormRepository.kt:135-145, 149-291, 391-398, 562-630`）
  - `refreshAndSync` 仅在 `err.httpCode == 401 && err.errorCode == "UNAUTHORIZED"` 时自动调用 `registerIdentity`（避免 `INVALID_APP_TOKEN` 重复请求）。
  - `createLobby` / `joinLobby` / `applyInvite` 记录绑定主账号 `ownerPhoneNumber`，防审批前换号静默上传错误账号；`sealLobby` 传入 `expectedMemberPublicKeys`。
  - `leaveDorm` 的本地 `cleanupAfterDormExit` 使用 `withContext(NonCancellable)` 保护；解密失败成员一并写入 `syncReport.failedMembers`；`DormRefreshOutcome` 扩展 `hasRoomKey`、`myMemberId`、`needsKeyRotation` 与细粒度 `DormMemberLocalSyncStatus`（区分 `KEY_UNAVAILABLE` / `DECRYPT_FAILED` / `LOGIN_FAILED`）。

---

## Batch 3：Android UI、ViewModel 状态管理、已有“代签”模块脱敏与体验打磨

### 3.1 `DormViewModel` 托管状态、消除竞态与切 Tab 中断（P1 #11 / P1 #12 / P1 #13）
- [x] **新增 `DormViewModel`（或导航作用域状态控制器）与 `Mutex` 串行化**（`screen/DormScreen.kt`、`navigation/DormNavGraph.kt`、新建 `feature/dorm/DormViewModel.kt`）
  - 托管 `DormUiState`、服务器时钟偏移（`serverTimeMs` + `SystemClock.elapsedRealtime()`）、写操作 `Mutex` 与轮询代际版本号，彻底消除：轮询/错误刷新/生成邀请破坏 `isActionBusy`、切 Tab 销毁状态闪现落地页与中断退寝清理、弹窗草稿丢失。
  - 修复所有协程 `runCatching` 吞 `CancellationException`（`DormScreen.kt:191, 342, 415, 435, 625`、`DormDialogs.kt:337`）。
  - 反转 `applyOutcome` 通知优先级为 `outcome.noticeMessage ?: syncReportSummary ?: toastMessage`，被移出寝室时弹出明确提示避免被“刷新完成”覆盖。
  - 新增 `Throwable.toDormDisplayMessage()` 过滤底层异常（防止暴露服务端 IP/端口），初始加载非预期异常调用 `logUnexpectedError()`。

### 3.2 性能、倒计时、状态展示与交互边界（P1 #13 / P2 #17 / P3）
- [x] **生命周期约束与消除每秒全页重组**（`DormScreen.kt:211-239`、`DormUiState.kt:54-86`、`DormDashboardSection.kt`、`DormLobbySection.kt`、`DormDialogs.kt:336-372`）
  - 轮询包裹在 `repeatOnLifecycle(Lifecycle.State.STARTED)` 中，失败增加退避；倒计时拆分为独立 `DormCountdownText`（使用校准后的服务器时间，到期自动退出），彻底移除顶层 `nowMs` 每秒重组。
  - `formatDormTimestamp` 改用 `DateTimeFormatter` 单例；`generateDormQrBitmap` 改用 `IntArray` + `setPixels`；`ShowDormInviteQrDialog` 缓存 `ImageBitmap`，加载中/失败/过期均有明确 UI 且过期后禁用复制分享。
  - 精简 `DormScreen.kt:100-125` 的 DataStore 流投影，移除冗余 `dormStateSnapshot` 订阅；为成员/申请/投票/事件动态列表加 `key(...)`。
- [x] **准确状态展示与交互防误触**（`DormDashboardSection.kt`、`DormLobbySection.kt`、`DormDialogs.kt`、`DormLandingSection.kt`、`DormScreen.kt`）
  - 正确渲染 `KEY_UNAVAILABLE`、`DECRYPT_FAILED`、`LOGIN_FAILED` 状态与 `needsKeyRotation` 横幅；`isAccountMismatch == true` 时禁用人脸修改；修复人脸总开关与单图勾选状态矛盾；`ensureLocalIdentity` 后保证 `myMemberId` 始终回填。
  - “不认识 / 拦截”与“取消本次建寝”增加二次确认弹窗；2 人寝室隐藏/禁用移出投票并引导直接退出；已有待处理移出提案的成员禁用“投票移出”；针对本人的移出提案增加不可投票说明；满员锁定时说明先调高上限；冲突错误码（`REQUEST_RESOLVED`/`PROPOSAL_RESOLVED`/`NOT_ACTIVE_MEMBER`）自动刷新。
  - 扫码无效二维码时提示并延后恢复扫描（不直接关相机），顶部提示文字增加半透明黑底白字；分享 `Intent` 包 `runCatching`；剪贴板判空并在 API 33+ 标记 `ClipDescription.EXTRA_IS_SENSITIVE`；粘贴框限制长度、改用 `coerceToText(context)` 并在校验成功后再关窗。
  - 统一引用 `DormRules` 常量（支持 2 人寝室与一致的邀请时长选项）、补齐长弹窗 `verticalScroll` / `FlowRow` / `Ellipsis` / ASCII 数字过滤 / `ShowDormInviteQrDialog` 关闭按钮忙态控制；Release 包隐藏 `local.properties` 与 `README.md` 路径；拆分 `DormScreen` 与 `DormDashboardSection` 超大函数，修正布尔变量命名与 `AppNavHost.kt:27` 注释。

### 3.3 已有“代签”模块隐私脱敏与一致性（P1 #13 / P3）
- [x] **补全 `isFromDorm` 室友手机号脱敏与删除提示**
  - `app/src/main/java/io/starsign/app/components/OtherUserSelectorComponent.kt:645`：对 `session.isFromDorm` 使用 `DormCrypto.maskPhoneNumber(session.phoneNumber)`。
  - `app/src/main/java/io/starsign/app/feature/otheruser/OtherUserSessionRepairDialog.kt:89`：对 `session.isFromDorm` 脱敏展示手机号。
  - `app/src/main/java/io/starsign/app/feature/otheruser/UserSettingsDialog.kt:183-192, 375`：删除 `isFromDorm` 室友时给出提示（下次寝室同步会恢复，彻底解除请前往“寝室”页退出）。

---

## Batch 4：回归测试补齐与全量验证

- [x] **扩展服务端测试 `server/dorm-sync/test_dorm_server.py`**
  - 覆盖其余 16+ HTTP 路由、鉴权与跨寝室 IDOR 越权矩阵、畸形类型输入（`displayName: 123` / `ttlMinutes: [1]/true/3.0` / `keyVersion: true` / 非 ASCII `X-App-Token` / `Transfer-Encoding: chunked` / `413` 断连）、非法 P-256 公钥拦截。
  - 覆盖状态机回归：锁门后审批被拒、`APPLICANT_ALREADY_IN_DORM` 取消不回滚、2 人寝室踢人拦截、离群后重算踢人提案、并发封口退大厅、`rotate_room_key` 禁止代写他人密文与非轮换态拒绝、`/invites/apply` 限流与 `recentRejected` 单次提示。
- [x] **扩展 Android 单元测试**
  - `DormCryptoTest`、`DormModelsTest`（含标点截断）、`DormAccountSyncEngineTest`（含 `syncedMemberPhones` 精准离群清理、防误删、脱敏手机号不匹配拦截、先裁剪人脸再下载配额）、以及新增 `DormRepository` / `DormViewModel` 状态机纯逻辑单测（密钥版本缺失不污染、未登录不固化空人脸偏好、时钟偏移计算）。
- [x] **全量编译与测试验证**
  - 运行 `D:\tools\venv\Scripts\python.exe -m unittest discover -s server/dorm-sync -p "test_*.py" -v`
  - 运行 `.\gradlew.bat :app:compileDebugKotlin` 与 `.\gradlew.bat :app:testDebugUnitTest --tests "io.starsign.app.data.dorm.*"`（日志按需输出至 `.temp/`）
  - 检查 `git status` / `git diff`，确认无遗留临时文件或误改动。
