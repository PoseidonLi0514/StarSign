# StarSign 诊断日志收集服务端

轻量级、零第三方依赖的 Python 3 HTTPS 日志收集服务，专为纯 IP + HTTPS（免备案无 SNI）及 SSH / Agent 排查设计。

## 目录内容

- `collector.py`：主服务（原生 TLS、Gzip 解压、Token 鉴权、限流、按日期/设备/分类归档、SQLite 索引、自动清理）
- `query_logs.py`：面向 Agent 与 SSH 的 CLI 查询工具
- `gen_self_signed_cert.sh`：生成 SAN 含目标 IP 的长期自签 ECDSA 证书
- `starsign-log-collector.service`：systemd 守护单元模板

## 服务端部署步骤

1. 拷贝文件到 `/opt/starsign-log-collector/`：
   ```bash
   mkdir -p /opt/starsign-log-collector /etc/starsign-log-collector /var/lib/starsign-logs
   cp collector.py query_logs.py gen_self_signed_cert.sh /opt/starsign-log-collector/
   chmod +x /opt/starsign-log-collector/*.py /opt/starsign-log-collector/*.sh
   ```
2. 生成自签 IP 证书：
   ```bash
   /opt/starsign-log-collector/gen_self_signed_cert.sh <SERVER_IP> /etc/starsign-log-collector
   ```
3. 创建环境变量文件 `/etc/starsign-log-collector/env`（权限 `600`）：
   ```ini
   LOG_BIND_HOST=0.0.0.0
   LOG_BIND_PORT=52235
   LOG_UPLOAD_TOKEN=<高强度随机Token>
   LOG_TLS_CERT=/etc/starsign-log-collector/server.crt
   LOG_TLS_KEY=/etc/starsign-log-collector/server.key
   LOG_DATA_DIR=/var/lib/starsign-logs
   LOG_RETENTION_DAYS=30
   ```
4. 安装并启动 systemd 服务：
   ```bash
   cp starsign-log-collector.service /etc/systemd/system/
   systemctl daemon-reload
   systemctl enable --now starsign-log-collector
   systemctl status starsign-log-collector
   ```

## 客户端本地配置（不入 Git）

将服务端生成的 `/etc/starsign-log-collector/server.crt` 拷贝到本地未跟踪路径（例如 `local-secrets/log-collector.crt`），并在项目根目录 `local.properties` 添加：

```properties
log.uploadEndpoint=https://<SERVER_IP>:52235
log.uploadToken=<与服务端一致的Token>
log.certFile=local-secrets/log-collector.crt
```

仓库源码中不包含任何真实服务器 IP、Token 或证书内容；未配置上述属性时，客户端自动跳过远程上传。

## Agent / SSH 常用查询命令

```bash
# 查看已上报设备列表（备注名/退化名、型号、Android版本、是否模拟器、崩溃/错误/签到数）
python3 /opt/starsign-log-collector/query_logs.py devices

# 查看最近崩溃并展开完整报告（含堆栈与崩溃前 50 条上下文）
python3 /opt/starsign-log-collector/query_logs.py crashes --limit 10
python3 /opt/starsign-log-collector/query_logs.py crash-detail <crash_id>

# 按分类、设备、关键词查询（category: crash|error|sign|fetch|http|lifecycle|route_ua）
python3 /opt/starsign-log-collector/query_logs.py events --category sign --since 24h --limit 50
python3 /opt/starsign-log-collector/query_logs.py events --category fetch --device 王*明 --grep fail

# 按 traceId 串联一次签到或拉取的全过程
python3 /opt/starsign-log-collector/query_logs.py trace <trace_id>

# 查看最新实时日志（默认隐藏普通 http 噪音，可加 --include-http）
python3 /opt/starsign-log-collector/query_logs.py tail --lines 50
```
