# StarSign 寝室同步协调服务端（E2EE 盲存）

轻量级、零第三方依赖的 Python 3 HTTPS + SQLite 服务，与 `server/log-collector` 采用相同的纯 IP + 自签证书固定部署模式。

## 安全边界

- **服务端零明文**：服务端数据库不保存任何学习通密码、完整手机号、设备码或人脸照片 ID；仅保存脱敏展示名/尾号、成员 P-256 公钥、客户端端到端加密后的账号密文（AES-256-GCM）以及经接收方公钥包裹的寝室密钥信封。
- **准入防偷渡**：
  - 面对面建寝采用 1 / 3 / 5 分钟限时 6 位随机建寝码 + 发起人核对名单封口（带 `expectedMemberIds` 防瞬时插队竞争校验）；
  - 补录采用短时效邀请二维码 + 严格过半数（`floor(N/2) + 1`）室友同意 + 任意 1 人“不认识”一票否决；
  - 满员自动锁定并关闭邀请通道，成员退出或被移出时自动触发寝室密钥轮换。

## 服务端部署步骤

1. 拷贝文件到 `/opt/starsign-dorm-sync/`：
   ```bash
   mkdir -p /opt/starsign-dorm-sync /etc/starsign-dorm-sync /var/lib/starsign-dorm
   cp dorm_server.py /opt/starsign-dorm-sync/
   chmod +x /opt/starsign-dorm-sync/dorm_server.py
   ```

2. 准备自签 IP 证书（可直接复用 `log-collector` 已生成的同 IP 证书，或用 `server/log-collector/gen_self_signed_cert.sh` 重新生成）：
   ```bash
   # 方式 A：复用同服务器的自签证书
   cp /etc/starsign-log-collector/server.crt /etc/starsign-dorm-sync/server.crt
   cp /etc/starsign-log-collector/server.key /etc/starsign-dorm-sync/server.key
   chmod 600 /etc/starsign-dorm-sync/server.key
   ```

3. 创建环境变量文件 `/etc/starsign-dorm-sync/env`（权限 `600`）：
   ```ini
   DORM_BIND_HOST=0.0.0.0
   DORM_BIND_PORT=52236
   DORM_APP_TOKEN=<高强度随机Token>
   DORM_TLS_CERT=/etc/starsign-dorm-sync/server.crt
   DORM_TLS_KEY=/etc/starsign-dorm-sync/server.key
   DORM_DB_PATH=/var/lib/starsign-dorm/dorm.sqlite3
   ```

4. 放行端口并启动 systemd 服务：
   ```bash
   cp starsign-dorm-sync.service /etc/systemd/system/
   systemctl daemon-reload
   systemctl enable --now starsign-dorm-sync
   systemctl status starsign-dorm-sync
   ```

## 客户端本地配置（不入 Git）

在项目根目录 `local.properties` 中添加（若与日志服务共用同台服务器自签证书，`dorm.certFile` 可直接指向 `local-secrets/log-collector.crt`）：

```properties
dorm.endpoint=https://<SERVER_IP>:52236
dorm.appToken=<与服务端 DORM_APP_TOKEN 一致>
dorm.certFile=local-secrets/log-collector.crt
```

若服务端部署在标准 HTTPS 域名下，可省略 `dorm.certFile`，客户端将自动使用系统 CA 校验。
