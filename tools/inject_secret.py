#!/usr/bin/env python3
"""把同一个 HMAC 共享密钥注入服务端 config.yml 与客户端 mod 源码，保证双端 MAC 一致。

用法：python3 tools/inject_secret.py <密钥>
  或：MCGE_SECRET=<密钥> ./build-all.sh

注意：密钥在客户端 jar 内必然可逆向（D008），它的作用只是让 VERIFIED 降采样生效，
不构成身份认证或免检。请当作可轮换的调度信号，不要用任何真实凭据当密钥。
"""
import os, sys, re

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
PLACEHOLDER = "<构建时注入>"

SERVER_CFG = os.path.join(ROOT, "MCGE/src/main/resources/config.yml")
CLIENT_JAVA = os.path.join(ROOT, "MCGE-Client/src/main/java/io/mcge/client/McgeAttestClient.java")


def replace(path, pattern, secret):
    with open(path, encoding="utf-8") as f:
        txt = f.read()
    new, n = re.subn(pattern, lambda m: m.group(1) + secret + m.group(2), txt, count=1)
    if n == 0:
        print("WARN 未找到占位符（可能已注入过）:", path)
        return
    with open(path, "w", encoding="utf-8") as f:
        f.write(new)
    print("OK 注入:", os.path.relpath(path, ROOT))


def main():
    if len(sys.argv) != 2:
        print("用法: python3 tools/inject_secret.py <密钥>")
        sys.exit(1)
    secret = sys.argv[1]
    if not secret or len(secret) < 8:
        print("密钥至少 8 个字符")
        sys.exit(1)
    if any(ch in secret for ch in ('"', "\n", "\r")):
        print("密钥不能含引号或换行")
        sys.exit(1)

    # 服务端 config.yml: secret: "<...>"（允许重复注入，替换当前值）
    replace(SERVER_CFG, r'(secret:\s*")[^"\n]*(")', secret)
    # 客户端源码: private static final String SECRET = "<...>";
    replace(CLIENT_JAVA, r'(SECRET\s*=\s*")[^"\n]*(";)', secret)

    # 一致性自检
    a = open(SERVER_CFG, encoding="utf-8").read()
    b = open(CLIENT_JAVA, encoding="utf-8").read()
    assert secret in a and secret in b, "双端密钥不一致"
    print("OK 双端密钥一致（长度 %d）" % len(secret))


if __name__ == "__main__":
    main()
