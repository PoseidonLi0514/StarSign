#!/usr/bin/env bash
set -euo pipefail

# 生成用于纯 IP HTTPS 的长期自签 ECDSA 证书（不依赖域名，避免触发云厂商 SNI 备案墙）
# 用法: ./gen_self_signed_cert.sh <SERVER_IP> [OUTPUT_DIR]

SERVER_IP="${1:-}"
OUT_DIR="${2:-/etc/starsign-log-collector}"

if [[ -z "$SERVER_IP" ]]; then
  echo "Usage: $0 <SERVER_IP> [OUTPUT_DIR]" >&2
  exit 1
fi

mkdir -p "$OUT_DIR"
chmod 700 "$OUT_DIR"

openssl ecparam -name prime256v1 -genkey -noout -out "$OUT_DIR/server.key"
openssl req -new -x509 \
  -key "$OUT_DIR/server.key" \
  -out "$OUT_DIR/server.crt" \
  -days 3650 \
  -sha256 \
  -subj "/CN=$SERVER_IP" \
  -addext "basicConstraints=critical,CA:FALSE" \
  -addext "keyUsage=critical,digitalSignature,keyEncipherment" \
  -addext "extendedKeyUsage=serverAuth" \
  -addext "subjectAltName=IP:$SERVER_IP"

chmod 600 "$OUT_DIR/server.key"
chmod 644 "$OUT_DIR/server.crt"

echo "Generated cert: $OUT_DIR/server.crt"
openssl x509 -in "$OUT_DIR/server.crt" -noout -subject -dates -fingerprint -sha256
