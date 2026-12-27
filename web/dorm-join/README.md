# StarSign SuperLink 静态跳转页部署指南（Cloudflare Pages / R2）

本目录仅包含纯静态跳转页（零外链、零统计、零服务端计算），用于配合寝室 v2 的 **动静分离 SuperLink** 方案：

- **业务 API 仍留国内纯 IP 低延迟服务器**；
- **SuperLink 跳转页托管于海外 HTTPS 域名**（如 Cloudflare Pages / R2 自定义域名），让微信/QQ 内分享的链接成为可点击的 `https://` 卡片，并在配置 `assetlinks.json` 后支持 Android App Links 直接唤起 StarSign；
- **零知识安全保障**：寝室加密密钥严格位于 URL Fragment（`#k=<roomKey>`），浏览器访问静态页时 HTTP 请求永远不会向静态托管服务器发送 `#k=`。

## 5 分钟部署（Cloudflare Pages 推荐）

1. 准备发布目录结构（使访问路径为 `https://<你的域名>/dorm/join` 且根目录暴露 `.well-known/assetlinks.json`）：
   ```text
   public/
   ├── .well-known/
   │   └── assetlinks.json        # 从 .well-known/assetlinks.json.example 复制并替换指纹
   └── dorm/
       └── join/
           └── index.html         # 从本目录 index.html 复制
   ```

2. 获取正式签名证书的 SHA-256 指纹并填入 `assetlinks.json`：
   ```bash
   keytool -list -v -keystore /path/to/starsign-release.jks -alias <your-key-alias>
   ```
   复制输出中的 `SHA256:` 一行（大写冒号分隔），替换 `assetlinks.json` 中的示例指纹。

3. 在 Cloudflare Dashboard → **Workers & Pages** → **Create** → **Pages** → **Direct Upload** 上传 `public/` 目录，并绑定你的自定义 HTTPS 域名（如 `https://dorm.example.com`）。
   - 验证静态页：`https://dorm.example.com/dorm/join` 可正常打开；
   - 验证 App Links 文件：`https://dorm.example.com/.well-known/assetlinks.json` 返回 `Content-Type: application/json` 且 HTTP 200。

4. 在 Android 构建环境中启用 SuperLink：
   - 本地开发：在根目录 `local.properties` 中添加：
     ```properties
     dorm.superlinkBaseUrl=https://dorm.example.com/dorm/join
     ```
   - GitHub Actions 正式发布：在仓库 **Settings → Secrets and variables → Actions → Variables** 新增：
     - Name: `DORM_SUPERLINK_BASE_URL`
     - Value: `https://dorm.example.com/dorm/join`

> 若暂未部署静态域名，可留空 `dorm.superlinkBaseUrl`，客户端将自动降级生成 `starsign://dorm-join?d=...&c=...#k=...` 协议链接，支持扫码直进与剪贴板一键识别。
