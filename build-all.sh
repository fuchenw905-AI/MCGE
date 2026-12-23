#!/usr/bin/env bash
# MCGE 一键构建：产出 dist/ 下两个可直接使用的 jar
# 前置：JDK 21、Gradle 8.10.2（或工程自带 wrapper）、可访问 Maven 仓库
set -euo pipefail
cd "$(dirname "$0")"

GRADLE="${GRADLE:-gradle}"
SECRET="${MCGE_SECRET:-}"

echo "== 注入共享密钥 =="
if [ -z "$SECRET" ]; then
  SECRET="$(python3 -c 'import secrets; print(secrets.token_hex(24))')"
  echo "（未提供 MCGE_SECRET，已自动生成随机密钥）"
fi
python3 tools/inject_secret.py "$SECRET"

mkdir -p dist

echo "== 1/2 服务端插件 =="
(cd MCGE-Server && "$GRADLE" --no-daemon clean build dist)

echo "== 2/2 客户端模组 =="
(cd MCGE-Client && "$GRADLE" --no-daemon clean build dist)

echo
echo "== 产物 =="
ls -lh dist/
echo
echo "部署："
echo "  dist/MCGE-2.0.0.jar          → 服务端 plugins/"
echo "  dist/mcge-attest-1.0.0.jar   → 分发客户端 .minecraft/mods/"
echo "  PacketEvents 2.11.0 Spigot 版 → 服务端 plugins/（前置）"
