# StarSign 寝室同步协调服务端（v2 · E2EE 盲存）

轻量级、零第三方依赖的 Python 3.10+ HTTPS + SQLite 服务，与 `server/log-collector` 采用相同的纯 IP + 自签证书固定部署模式（或可前置反向代理）。

> **协议变更说明**：v2 为破坏性重构版本，不兼容 v0.6.0 的旧库与 `/v1/*` 接口。旧客户端访问 `/v1/*` 时将统一收到 `410 GONE`（`error = "UPGRADE_REQUIRED"`）。

## 架构与模块划分

服务端保持零第三方依赖，拆分为三个独立模块（与既有 `starsign-dorm-sync.service` 完全兼容）：

- `dorm_server.py`：入口文件，负责环境变量加载、Fail-Closed 校验、加固 HTTP/1.1 + 异步 TLS 握手服务器与 `/v2/*` 路由分发；
- `dorm_security.py`：设备密钥加盐 HMAC-SHA256 鉴权、滑动窗口限流器、受信任反代 CIDR 解析及 AES-256-GCM 密文与盲哈希校验；
- `dorm_store.py`：SQLite WAL 8 表（`identities` / `dorms` / `dorm_members` / `dorm_accounts` / `invites` / `join_requests` / `dorm_events` / `dorm_member_stats`）与核心事务引擎（已有 v2 库自动无损升级至 Schema 3）。

## 安全边界

- **服务端零明文**：服务端不保存任何学习通密码、完整手机号、设备码、人脸照片 ID 或寝室对称密钥 `roomKey`；仅保存脱敏展示名/尾号、HMAC-SHA256 手机号盲哈希 `phone_hash` 以及客户端 AES-256-GCM 加密后的密文。
- **单群主极简治理**：建寝即 `ACTIVE`；仅群主可生成/作废 SuperLink 邀请码（可选免审批一步直进或需群主审批）、批量预导入本地室友、审批普通成员的推荐导入、调整设置、移出成员、转让群主或解散寝室。
- **盲哈希自动认领**：室友本人后续入群或同步本人账号时，若 `phone_hash` 命中同寝室未认领的托管槽位（`PREIMPORTED` / `NOMINATED`），事务内原子升格为 `SELF` 并覆盖最新密文。
- **条件短路**：`GET /v2/me/state?ifEpoch=<n>` 在状态未变化时返回 `304 Not Modified` 零正文响应，大幅降低静默自动同步开销。
- **默认 Fail-Closed**：生产启动必须配置 `DORM_APP_TOKEN`（仅本地联调可显式设置 `DORM_ALLOW_NO_APP_TOKEN=true`）。

## 从 v1 清空旧库切换至 v2 部署步骤

```bash
# 1. 停止旧服务并清空 v1 旧库（v2 与 v1 表结构及协议不兼容）
systemctl stop starsign-dorm-sync
rm -f /var/lib/starsign-dorm/dorm.sqlite3 /var/lib/starsign-dorm/dorm.sqlite3-wal /var/lib/starsign-dorm/dorm.sqlite3-shm

# 2. 部署三个服务端 Python 模块
install -d -m 755 /opt/starsign-dorm-sync
cp dorm_server.py dorm_security.py dorm_store.py /opt/starsign-dorm-sync/
chmod 755 /opt/starsign-dorm-sync/dorm_server.py
chmod 644 /opt/starsign-dorm-sync/dorm_security.py /opt/starsign-dorm-sync/dorm_store.py

# 3. 启动并确认健康状态（protocolVersion 应为 2）
systemctl restart starsign-dorm-sync
systemctl status starsign-dorm-sync
curl -k https://127.0.0.1:52236/health
```

## 首次部署步骤

1. 创建专用低权系统账号并初始化目录权限：
   ```bash
   useradd --system --no-create-home --shell /usr/sbin/nologin starsign-dorm
   mkdir -p /opt/starsign-dorm-sync /etc/starsign-dorm-sync /var/lib/starsign-dorm
   cp dorm_server.py dorm_security.py dorm_store.py /opt/starsign-dorm-sync/
   chmod 755 /opt/starsign-dorm-sync/dorm_server.py
   chmod 644 /opt/starsign-dorm-sync/dorm_security.py /opt/starsign-dorm-sync/dorm_store.py
   chown -R starsign-dorm:starsign-dorm /var/lib/starsign-dorm
   chmod 700 /var/lib/starsign-dorm
   ```

2. 准备自签 IP 证书（可直接复用 `log-collector` 已生成的同 IP 证书）：
   ```bash
   cp /etc/starsign-log-collector/server.crt /etc/starsign-dorm-sync/server.crt
   cp /etc/starsign-log-collector/server.key /etc/starsign-dorm-sync/server.key
   chown root:starsign-dorm /etc/starsign-dorm-sync /etc/starsign-dorm-sync/server.crt /etc/starsign-dorm-sync/server.key
   chmod 750 /etc/starsign-dorm-sync
   chmod 644 /etc/starsign-dorm-sync/server.crt
   chmod 640 /etc/starsign-dorm-sync/server.key
   ```

3. 创建环境变量文件 `/etc/starsign-dorm-sync/env`（仅 `root` 可写、`starsign-dorm` 组可读）：
   ```ini
   DORM_BIND_HOST=0.0.0.0
   DORM_BIND_PORT=52236
   DORM_APP_TOKEN=<高强度随机Token>
   DORM_TLS_CERT=/etc/starsign-dorm-sync/server.crt
   DORM_TLS_KEY=/etc/starsign-dorm-sync/server.key
   DORM_DB_PATH=/var/lib/starsign-dorm/dorm.sqlite3
   # 可选：全局配额与限流微调
   # DORM_MAX_TOTAL_DORMS=500
   # DORM_MAX_PENDING_PER_DORM=20
   # DORM_TRUSTED_PROXIES=127.0.0.1,::1
   ```
   ```bash
   chown root:starsign-dorm /etc/starsign-dorm-sync/env
   chmod 640 /etc/starsign-dorm-sync/env
   ```

4. 放行端口并启动 systemd 服务：
   ```bash
   cp starsign-dorm-sync.service /etc/systemd/system/
   systemctl daemon-reload
   systemctl enable --now starsign-dorm-sync
   systemctl status starsign-dorm-sync
   ```

## 本地测试

```powershell
D:\tools\venv\Scripts\python.exe -m unittest discover -s server/dorm-sync -p "test_*.py" -v
```

## SQLite WAL 在线安全备份

服务端数据库运行在 SQLite WAL 模式下，**切勿直接 `cp dorm.sqlite3`**。请使用在线备份命令：

```bash
install -d -o starsign-dorm -g starsign-dorm -m 700 /var/backups/starsign-dorm
sudo -u starsign-dorm sqlite3 /var/lib/starsign-dorm/dorm.sqlite3 ".backup '/var/backups/starsign-dorm/dorm-$(date +%F-%H%M).sqlite3'"
```
