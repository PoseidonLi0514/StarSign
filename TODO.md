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
