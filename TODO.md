# StarSign 寝室同步 v2 极简重构改造计划

> **状态**：v2 重构已于分支 `refactor/dorm-sync-v2` 实施并验证完成，待合并发布与服务端清库部署  
> **前序归档**：`docs/archive/DORM_SYNC_V1_REVIEW_TODO.md`  
> **建议开发分支**：`refactor/dorm-sync-v2`（基于 `main`，破坏性重构，不兼容 v0.6.0 旧寝室库与 `/v1/*` 协议）  
> **目标**：将寝室模块从当前 ~10.4k 行（Android 7,172 行 + 服务端 3,197 行）的重型非对称 E2EE + 民主投票状态机，重构为**极致轻量、使用无感、服务端零明文、且可扩展为长期寝室协作底座**的 v2 架构。

---

## 一、v1 与 v2 核心架构对比

| 维度 | 现状（v1 / v0.6.0） | 目标（v2 重构） |
| --- | --- | --- |
| **加密机制** | P-256 ECDH + HKDF + `key_envelopes` + 密钥版本轮换（服务端手写曲线数学校验） | **单群对称 `roomKey`（AES-256-GCM）**，通过 SuperLink `#k=` 离线传递，服务端依然零明文 |
| **入群握手** | 两阶段：审批放信封 → 新人必须二次上线解包 `roomKey` 才算真正入群 | **一步生效**：点开链接即拥有 `#k=`，入群或提交审批时同步加密上传账号，无需二次上线 |
| **建群与拉人入口** | 双入口：短时 6 位码 Lobby 封群 + 邀请链接（未注册系统 Deep Link） | **单入口**：建群即 `ACTIVE`；群主统一发 **SuperLink + 二维码**（支持系统深链与微信跳转） |
| **冷启动（已有室友）** | 必须等每个室友都上线手动进群，全寝才可用 | **群主预导入 + 成员推荐导入**（经群主审批）+ 本人日后入群凭手机号盲哈希自动认领 |
| **群治理** | 全员 `>50%` 民主投票（入群/踢人）+ 1 票否决 | **单群主制**：仅群主可发码/审批/踢人/转让/解散；发码默认一步直进，可选“需群主审批” |
| **退群与密钥轮换** | 触发懒轮换 `rotateRoomKey` + 全员重传；退群清空一切关联账号（含原手动室友） | **取消密钥轮换**（服务端即时吊销访问权）；退群清理**按来源区分**，保留原手动扫码账号 |
| **同步时机** | `STATUS_ACTIVE` 零轮询、切 Tab 不刷新、改密码/人脸须手动点同步 | **纯 HTTP 静默自动同步**：App 回前台 / 进寝室页 / 代签选人前节流拉取 + 本地变更自动上报 |
| **SuperLink 托管** | 无（纯 `starsign://` 文本，微信不可点） | **动静分离**：API 留国内纯 IP 低延迟；国外静态托管仅挂几 KB 跳转页 + `assetlinks.json` |
| **代码与表规模（估算）** | SQLite 11 张表；服务端 3,197 行；Android 7,172 行 | SQLite 6~7 张表；服务端预计 ~1,200 行（拆模块）；Android 预计减半以上 |

---

## 二、协议与密码学规范（v2）

### 2.1 对称 E2EE 与盲哈希原语（`DormCrypto.kt`）
- **`roomKey`**：建群时在群主客户端用 `SecureRandom` 生成 32 字节（256-bit）密钥，Base64URL 无填充编码（43 字符），**永不上传至任何服务器**。
- **账号载荷加密**：
  - 明文：UTF-8 JSON `DormAccountPayload`（`phoneNumber`, `encryptedPassword`, `userName`, `faceObjectIds`, `deviceCode`, `uniqueId`, `deviceModel`, `updatedAtMs`）。
  - 算法：`AES-256-GCM`，12 字节随机 IV，128-bit Tag。
  - AAD：`"starsign-dorm:v2:$dormId:$phoneHash"`（将密文与所属寝室及目标手机号盲哈希绑定，防跨寝室/跨槽位密文替换）。
- **手机号盲匹配哈希（`phoneHash`）**：
  - `phoneHash = Hex(HMAC-SHA256(key = roomKey, data = "starsign-dorm-phone:v2:$dormId:${phoneNumber.trim()}"))`
  - 用途：服务端不存明文手机号，仅凭 `(dorm_id, phone_hash)` 唯一约束完成**去重**与**预导入/推荐账号自动认领**。
- **脱敏展示**：沿用 `maskPhoneNumber()`（如 `138****5678`），解密后客户端校验 `maskPhoneNumber(payload.phoneNumber) == account.maskedPhone` 与 `computePhoneHash(roomKey, dormId, payload.phoneNumber) == account.phoneHash`，防止恶意成员伪造他人手机号劫持本地手动账号。

### 2.2 SuperLink 统一格式与动静分离
- **推荐格式（配置了 `dorm.superlinkBaseUrl` 时）**：
  `https://<STATIC_DOMAIN>/dorm/join?d=<dormId>&c=<inviteCode>#k=<roomKeyB64Url>`
- **兜底自定义协议（未配置静态域名或静态页拉起时）**：
  `starsign://dorm-join?d=<dormId>&c=<inviteCode>#k=<roomKeyB64Url>`
- **安全约束**：
  - `roomKey` 严格位于 `#k=`（URL Fragment），浏览器请求静态 HTML 跳转页时 **HTTP 协议层永不发送 Fragment**；
  - 静态页面零第三方统计脚本、零外链 CDN，仅客户端 JS 读取 `location.search` 与 `location.hash` 拼装 `starsign://dorm-join?...#k=...`；
  - 二维码内容与分享文本共用上述同一条 URL；App 内扫码直接离线解析参数并直连国内纯 IP API，**零境外网络请求**。

### 2.3 服务端鉴权与限流策略
- 保留 `X-App-Token`（Fail-Closed，允许熟人小范围自然扩散）与 `X-Member-Id` + `X-Member-Secret`（服务端加随机盐 HMAC-SHA256 存储）。
- 保留 IP 级滑动窗口限流（支持 `DORM_TRUSTED_PROXIES`），新增全局配额保护：`DORM_MAX_TOTAL_DORMS`（如默认 `500`）、单寝室最大人数（2~12，默认 6）、单寝室托管/活跃账号总数上限（默认 `maxMembers`）、单寝室待审上限（20）。
- 旧版 `/v1/*` 路由统一返回 `410 GONE`（`errorCode = "UPGRADE_REQUIRED"`），提示旧版客户端升级。

---

## 三、服务端数据模型与 API 契约（`server/dorm-sync/`）

### 3.1 SQLite 表结构（从 11 表精简为 7 张轻量表）
1. **`identities`**：`(member_id PK, secret_hash, display_name, masked_phone, created_at_ms, last_seen_at_ms)`（移除 `public_key_b64`）。
2. **`dorms`**：`(dorm_id PK, dorm_name, owner_member_id, max_members, is_locked, membership_epoch, created_at_ms, updated_at_ms)`（移除 `status`/`lobby_*`/`key_version`/`needs_key_rotation`）。
3. **`dorm_members`**：`(dorm_id, member_id, role ['OWNER'|'MEMBER'], display_name, masked_phone, joined_at_ms, PRIMARY KEY(dorm_id, member_id))`（**二期协作底座核心成员表**）。
4. **`dorm_accounts`**（统一自传 / 预导入 / 推荐导入三合一）：
   - `(account_id PK, dorm_id, phone_hash, owner_member_id NULLABLE, source_type ['SELF'|'PREIMPORTED'|'NOMINATED'], uploaded_by_member_id, status ['ACTIVE'|'PENDING_NOMINATION'], display_name, masked_phone, has_face_photos, iv_b64, ciphertext_b64, payload_version, created_at_ms, updated_at_ms)`
   - 唯一约束：`UNIQUE(dorm_id, phone_hash)`
   - 认领规则：成员入群或更新本人账号时若匹配同寝室 `phone_hash`，事务内原子更新 `owner_member_id = member_id, source_type = 'SELF', status = 'ACTIVE'` 并覆盖最新密文。
5. **`invites`**：`(invite_id PK, dorm_id, token_hash, created_by_member_id, requires_approval, max_uses, used_count, expires_at_ms, is_revoked, created_at_ms)`（仅群主可创建，支持定时/限次/撤回及“是否需审批”开关）。
6. **`join_requests`**（仅 `invite.requires_approval == 1` 时产生）：
   - `(request_id PK, dorm_id, invite_id, applicant_member_id, display_name, masked_phone, phone_hash, has_face_photos, iv_b64, ciphertext_b64, status ['PENDING'|'APPROVED'|'REJECTED'|'CANCELLED'|'EXPIRED'], expires_at_ms, notified_at_ms, created_at_ms, resolved_at_ms)`
   - 审批通过时在单事务内直接写入 `dorm_members` 并将请求中已上传的密文升格/认领至 `dorm_accounts`，**无需申请人再次上线**；拒绝/过期/批准后立即清空请求表中的 `iv_b64`/`ciphertext_b64`。
7. **`dorm_events`**（轻量动态日志，每寝室上限 50 条）：`(event_id PK, dorm_id, event_type, actor_name, summary, created_at_ms)`。

### 3.2 HTTP API 清单（`/v2/*`）
| 路由 | 权限 | 说明 |
| --- | --- | --- |
| `POST /v2/identities/register` | AppToken | 注册/刷新设备身份与展示资料 |
| `GET /v2/me/state` | Member | 获取当前全量快照（`status: NONE \| PENDING \| ACTIVE`、`dorm`、`members`、`accounts`、`pendingJoinRequests`、`pendingNominations`、`activeInvite`、`events`、`recentNotice`、`serverTimeMs`），支持 `?ifEpoch=<n>` 轻量化 304/未变更短路 |
| `POST /v2/dorms` | Member | 创建寝室（立即 `ACTIVE`），一次提交群主本人加密账号 + 可选首批预导入本地室友账号列表 |
| `PATCH /v2/dorms/{id}/settings` | Owner | 修改寝室名、人数上限、锁定开关 |
| `POST /v2/dorms/{id}/leave` | Member | 主动退寝（若群主退出则自动顺延给最早入群成员，无成员则自动解散） |
| `DELETE /v2/dorms/{id}` | Owner | 群主直接解散寝室 |
| `POST /v2/dorms/{id}/transfer-owner` | Owner | 群主主动转让群主身份给指定活跃成员 |
| `POST /v2/dorms/{id}/members/{targetId}/kick` | Owner | 群主移出成员（服务端同步删除其 `dorm_members` 与本人 `dorm_accounts`，立即吊销访问权） |
| `PUT /v2/dorms/{id}/accounts/self` | Member | 上传/静默更新本人主账号密文（自动认领同 `phone_hash` 托管槽位） |
| `POST /v2/dorms/{id}/accounts/preimport` | Owner | 群主批量预导入本地已有室友加密账号（立即 `ACTIVE`） |
| `DELETE /v2/dorms/{id}/accounts/{accountId}` | Owner | 群主删除未认领的托管账号 |
| `POST /v2/dorms/{id}/nominations` | Member | 普通成员从本地 `otherUsers` 提交“推荐导入账号申请”（`PENDING_NOMINATION`） |
| `POST /v2/dorms/{id}/nominations/{accountId}/decide` | Owner | 群主一键同意（转 `ACTIVE`）或拒绝（删除记录）推荐导入 |
| `POST /v2/dorms/{id}/invites` | Owner | 生成邀请码（`ttlMinutes` / `maxUses` / `requiresApproval`），自动作废旧邀请码 |
| `DELETE /v2/dorms/{id}/invites/{inviteId}` | Owner | 手动作废当前邀请码 |
| `POST /v2/dorms/invites/preview` | AppToken | 预览邀请所属寝室信息（寝室名、成员数、是否需审批、是否已锁/满员） |
| `POST /v2/dorms/invites/join` | Member | 统一入群入口（携带申请人本人加密载荷 + `phoneHash`）：免审批则直接入群并认领返回 `ACTIVE`；需审批则落入 `join_requests(PENDING)` |
| `POST /v2/dorms/{id}/requests/{reqId}/decide` | Owner | 群主一键同意（单事务激活成员+落库密文）或拒绝入群申请 |
| `POST /v2/dorms/requests/{reqId}/cancel` | Member | 申请人取消待审批申请 |

### 3.3 服务端目录拆分（保持零第三方依赖与现有 systemd 兼容）
- `server/dorm-sync/dorm_server.py`：入口文件（与 `starsign-dorm-sync.service` 的 `ExecStart=/usr/bin/python3 -B /opt/starsign-dorm-sync/dorm_server.py` 完全兼容），负责配置加载、加固 HTTP/1.1+TLS 服务与路由分发。
- `server/dorm-sync/dorm_security.py`：滑动窗口限流器、加盐 HMAC 鉴权、严格类型与密文格式校验（彻底移除手写 P-256 曲线校验）。
- `server/dorm-sync/dorm_store.py`：SQLite 7 表建表/清理与全部核心业务事务。
- `server/dorm-sync/test_dorm_server.py`：面向 v2 协议重写的高覆盖单测与回归测试。

---

## 四、Android 客户端改造清单

### 4.1 Proto DataStore 瘦身（`app/src/main/proto/datastore.proto`）
- `DormLocalState`：
  - 将 v1 废弃字段标记 `reserved` 或保留编号防反序列化冲突（`ecPublicKeyB64 = 3`, `ecPrivateKeyB64 = 4`, `keyVersion = 8`, `lobbyCode = 18`, `lobbyExpiresAtMs = 19`, `lastKeyVersionSynced = 25`, `syncedMemberPhones = 26`）；
  - 保留并复用：`memberId`, `authSecret`, `dormId`, `dormName`, `membershipStatus`, `roomKeyB64`, `managedTagId`, `selectedFaceObjectIds`, `isAttachFacePhotos`, `isFacePreferenceInitialized`, `lastSyncedPayloadHash`, `lastSyncTimestamp`, `pendingRequestId`, `maxMembers`, `isLocked`, `role`, `ownerPhoneNumber`；
  - 新增：`uint64 membershipEpoch = 27;`（配合条件拉取短路）、`map<string, string> syncedAccountPhones = 28;`（记录 `accountId -> phoneNumber`）、`map<string, uint64> syncedAccountVersions = 29;`（按 `accountId -> payloadVersion` 做增量同步判断）。
- `ChaoxingOtherUserSession`：
  - 复用既有 `isFromDorm = 16`、`dormId = 17`，并确立**严格来源不变量**：
    - `isFromDorm == true`：仅标记“由寝室首次导入到本地的新账号” → 列表/代签脱敏、禁止二次转存分享、**退群/解散或该槽位被移除时自动删除**；
    - `isFromDorm == false`：进群/建群前原本就手动扫码加过的本地账号 → 可关联 `dormId` 与寝室标签并同步刷新其密码/人脸，但**永不覆写为 `isFromDorm = true`**，退群/解散时**只摘除寝室标签，完整保留原账号**。

### 4.2 数据层与无感同步调度（`app/src/main/java/io/starsign/app/data/dorm/`）
- **大幅瘦身**：
  - `DormCrypto.kt`（~303 行 → 约 120 行）：仅保留对称 `roomKey` 生成、AES-256-GCM 加解密、HMAC-SHA256 `phoneHash`、手机号脱敏、随机密钥生成。
  - `DormModels.kt`：替换为 v2 DTO、`DormSuperLink` 解析器（同时兼容 `https://<domain>/dorm/join?d=...&c=...#k=...`、`starsign://dorm-join?d=...&c=...#k=...` 及混杂中文分享文案）与 `DormRules`。
  - `DormApiClient.kt`：切换 `/v2/*` 接口，保留 HTTPS 强制、自签证书固定、`followRedirects(false)`、`Proxy.NO_PROXY` 与 `410 UPGRADE_REQUIRED` 友好提示。
  - `DormAccountSyncEngine.kt`：改为遍历统一 `accounts` 池同步（跳过本人主账号与已最新条目），落实上述 `isFromDorm` 来源区分退群清理与精确离群清理。
  - `DormRepository.kt`（1,264 行 → 约 500 行）：彻底删除 Lobby、投票、密钥包裹、轮换逻辑；新增 `createDormWithPreImports`、`preImportOtherUsers`、`nominateOtherUser`、`decideNomination`、`joinByInvite`、`decideJoinRequest`、`transferOwner`、`dissolveDorm`、`kickMember`、`syncIfChanged`（轻量自动同步入口）。
- **新增 `DormAutoSyncCoordinator.kt`（约 120 行，由 `DormRepositoryProvider` 持有应用级单例）**：
  - **纯 HTTP 节流静默拉取**：
    - App 回到前台（`StarSignApp.kt` 监听 `Lifecycle.Event.ON_START`，节流 30 秒）；
    - 进入/切回寝室页（`DormScreen.kt` 在 `Lifecycle.State.STARTED` 立即触发，节流 5 秒）；
    - 打开代签选人组件前（`OtherUserSelectorComponent.kt` 异步非阻塞触发，节流 30 秒，不阻塞选人列表首帧）。
  - **本地变更静默自动上报**：监听 `chaoxingDataStore` 中主账号登录态密码、已选人脸图、虚拟设备信息变化（仅在 `status == ACTIVE && !isAccountMismatch` 时防抖 1.5 秒自动加密上传，彻底告别 `isLocalProfileDirty` 卡手动按钮）。
  - 异常静默记录至 `DormDiagnosticLog`，不弹打扰性 Toast，遵守 `runCatching` 传播 `CancellationException` 规范。

### 4.3 Deep Link、SuperLink 与剪贴板接入
- `app/build.gradle`、`local.properties.example`、`.github/workflows/release-r2.yml`：
  - 新增可选配置 `dorm.superlinkBaseUrl` / `DORM_SUPERLINK_BASE_URL`（如 `https://your-domain.example.com/dorm/join`），解析出 `dormSuperlinkHost` 与 `dormSuperlinkPathPrefix` 注入 `manifestPlaceholders` 及 `BuildConfig.DORM_SUPERLINK_BASE_URL_B64`；未配置时自动降级为 `starsign://dorm-join`。
- `app/src/main/AndroidManifest.xml`：
  - 在 `MainActivity` 增加 `starsign://dorm-join` `<intent-filter>`；当配置了 `dormSuperlinkHost` 时同时支持 `https://<host><pathPrefix>` Android App Links（`android:autoVerify="true"`）。
- `app/src/main/java/io/starsign/app/shell/AppExternalEvent.kt` & `StarSignApp.kt`：
  - 扩展 `AppExternalEvent.OpenDormInvite(id, rawInviteUrl)`，复用 `MainActivity` 既有冷启动 `onCreate` + 热启动 `onNewIntent` 事件队列，自动切换到 `DormGraphDestination` 并弹出入寝预览确认框。
- `DormScreen.kt`：未入寝状态下进入页面时，若剪贴板包含合法 SuperLink / `starsign://dorm-join` 文本，展示轻提示横幅一键直达入寝预览。

### 4.4 UI 层瘦身（`app/src/main/java/io/starsign/app/feature/dorm/` & `DormScreen.kt`）
- **删除**：`DormLobbySection.kt`（彻底退出历史舞台）。
- **精简改造**：
  - `DormLandingSection.kt`：聚焦两大主操作——“创建寝室（可顺手勾选预导入本地室友）”与“扫码 / 粘贴链接加入”。
  - `DormDashboardSection.kt`：重构为清晰 5 块卡片——寝室概览与同步状态、群主邀请卡（SuperLink 二维码/复制分享/审批开关/作废/锁定）、群主待办卡（仅在有待审入群申请或成员推荐导入时显示）、寝室成员与账号池列表（清晰区分“在线成员”与“托管待认领账号”，内置群主“预导入”与成员“推荐本地室友”按钮）、本人人脸同步与底部退出/转让/解散。
  - `DormPendingSection.kt`：保留极简页（仅群主开启审批时出现），明确提示“你的加密账号已随申请提交，群主同意后自动连通，无需重新操作”，保持 5 秒轻轮询。
  - `DormDialogs.kt`：从 13 个弹窗收敛至约 7 个高复用弹窗（创建寝室含本地室友多选、生成并展示 SuperLink/二维码、入寝预览确认、本地室友多选[复用于群主预导入与成员推荐]、粘贴链接、转让群主、通用二次确认）。
  - `DormViewModel.kt` & `DormUiState.kt`：移除所有 Lobby / 投票 / 轮换状态，直接对接 `DormAutoSyncCoordinator` 与 `pendingInviteUrl`。

---

## 五、分阶段实施清单（Batch 0 ~ Batch 5）

### Batch 0：准备工作与分支隔离
- [x] 从当前 `main` 新建重构分支 `refactor/dorm-sync-v2`。
- [x] 核对现有非寝室外部触点（`OtherUserScreen.kt`、`OtherUserList.kt`、`OtherUserSelectorComponent.kt`、`TagEditorDialog.kt`、`OtherUserSessionRepairDialog.kt`、`UserSettingsDialog.kt`、`ChaoxingHttpRequesterPool.kt`），确保依赖的 `DormCrypto.maskPhoneNumber` 与 `isFromDorm` 字段签名平稳衔接。

### Batch 1：服务端 v2 瘦身重写与单元测试（`server/dorm-sync/`）
- [x] 拆分为 `dorm_security.py`、`dorm_store.py`、`dorm_server.py` 三个零第三方依赖模块，实现 7 表 SQLite Schema 与全部 `/v2/*` 路由（`/v1/*` 返回 `410 UPGRADE_REQUIRED`）。
- [x] 实现核心事务：建寝带批量预导入、免审批一步直进、审批单事务激活+密文落库、推荐导入审批、盲哈希 `phone_hash` 自动认领、群主踢人/转让/解散、邀请码限次/限时/撤回、全局房间配额与限流。
- [x] 重写 `server/dorm-sync/test_dorm_server.py`，覆盖所有路由、鉴权越权矩阵、一步直进/审批直通、预导入与推荐认领、退群群主顺延、限流配额、畸形输入与 `/v1/*` 410 拦截。
- [x] 更新 `server/dorm-sync/README.md`（补充 v2 架构说明、清空旧库切换步骤与多文件部署说明），运行 `D:\tools\venv\Scripts\python.exe -m unittest discover -s server/dorm-sync -p "test_*.py" -v` 确认全绿。

### Batch 2：SuperLink 静态跳转页与构建配置（`web/dorm-join/` & Gradle/CI）
- [x] 新增 `web/dorm-join/index.html`（零外链、纯本地解析 `#k=` 跳转 `starsign://dorm-join`、微信内置浏览器引导、一键复制兜底）、`web/dorm-join/.well-known/assetlinks.json.example` 与 `web/dorm-join/README.md`（Cloudflare Pages / R2 自定义域名 5 分钟部署指南）。
- [x] 更新 `app/build.gradle`、`local.properties.example`、`.github/workflows/release-r2.yml`，接入可选 `dorm.superlinkBaseUrl` / `DORM_SUPERLINK_BASE_URL` 与 Manifest 占位符。

### Batch 3：Android Proto 与 `data/dorm/` 核心层重写 + 单测
- [x] 更新 `app/src/main/proto/datastore.proto`（清理 `DormLocalState` 废弃字段，新增 `membershipEpoch`、`syncedAccountPhones`、`syncedAccountVersions`）。
- [x] 重写 `DormCrypto.kt`、`DormModels.kt`、`DormApiClient.kt`、`DormAccountSyncEngine.kt`、`DormRepository.kt`、`DormDiagnosticLog.kt`；新增 `DormAutoSyncCoordinator.kt` 并在 `DormRepositoryProvider.kt` 统一托管。
- [x] 严格实现来源区分清理逻辑（`isFromDorm == true` 退群/离群清理；`isFromDorm == false` 原手动室友保留并仅摘除寝室托管标签）。
- [x] 重写 `app/src/test/java/io/starsign/app/data/dorm/` 下全部单元测试（`DormCryptoTest`、`DormModelsTest`、`DormAccountSyncEngineTest`、`DormStateLogicTest`），运行定向测试与 `.\gradlew.bat :app:compileDebugKotlin` 验证通过。

### Batch 4：Deep Link、无感同步挂接与 UI 层瘦身
- [x] 配置 `AndroidManifest.xml`（`starsign://dorm-join` + 可选 HTTPS App Links），扩展 `AppExternalEvent.kt` 与 `StarSignApp.kt` 实现冷/热启动直达寝室预览弹窗。
- [x] 在 `StarSignApp.kt`（前台恢复）、`DormScreen.kt`（进页/切回 + `PENDING` 轮询）与 `OtherUserSelectorComponent.kt`（选人前静默节流拉取）接入 `DormAutoSyncCoordinator`。
- [x] 删除 `DormLobbySection.kt`，重构 `DormUiState.kt`、`DormViewModel.kt`、`DormLandingSection.kt`、`DormDashboardSection.kt`、`DormPendingSection.kt`、`DormDialogs.kt`、`DormScreen.kt`。
- [x] 检查已有代签界面（`OtherUserScreen.kt`、`UserSettingsDialog.kt` 等）对 `isFromDorm` 与原手动账号的展示/删除提示一致性。

### Batch 5：全量验证、模拟联调与上线准备
- [x] 运行服务端全量单测 + Android `.\gradlew.bat :app:compileDebugKotlin` + `.\gradlew.bat :app:testDebugUnitTest --tests "io.starsign.app.data.dorm.*"`（日志统一输出至 `.temp/`）。
- [x] 编写/更新 `.temp/` 下的端到端多角色模拟脚本，实测全流程：群主建寝并预导入 → 室友 A 点 SuperLink 一步直进 → 成员推荐本地室友 → 群主批准 → 本人后续扫码自动认领 → 改密码/人脸静默同步 → 退群保留原手动室友并清理寝室新导入账号。
- [x] 检查 `git status` / `git diff` 确认无临时文件误提交，整理服务端清库重部署与 Cloudflare 静态跳转页上线操作清单。

---

## 六、二期寝室协作底座预留说明（本期不提前开发）
- v2 将 **`dorm_members`（真实入群成员）** 与 **`dorm_accounts`（共享代签账号池）** 明确解耦，并将 `membership_epoch`、`dorm_events` 与 `DormAutoSyncCoordinator` 的纯 HTTP 静默拉取管线做成通用骨架；
- 二期扩展“代签状态同步（谁已替全寝签到）”“寝室签到提醒/任务看板”时，只需在服务端新增 `dorm_sign_records` / `dorm_tasks` 表并挂载在 `(dorm_id, member_id)` 下，客户端复用同一套身份鉴权与 `DormAutoSyncCoordinator` 即可无痛迭代。
