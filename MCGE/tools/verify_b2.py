#!/usr/bin/env python3
"""B2 静态一致性自检：防协议/代码/配置/文档漂移。零第三方依赖。

用法：python3 tools/verify_b2.py   （在工程根 /data/workspace/MCGE 下执行）
实机编译+自测另由 shell 执行，本脚本只做静态核对。
"""
import os, re, sys, glob

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
WS = os.path.dirname(ROOT)
ok, bad = 0, 0

def chk(name, cond):
    global ok, bad
    if cond: ok += 1; print("PASS " + name)
    else:    bad += 1; print("FAIL " + name)

def rd(p):
    with open(p, encoding="utf-8") as f: return f.read()

def java(p): return rd(os.path.join(ROOT, p))
def doc(p):  return rd(os.path.join(WS, p))

# 1. 源码文件齐全且包名/类名匹配
srcs = sorted(glob.glob(os.path.join(ROOT, "src/main/java/io/mcge/**/*.java"), recursive=True))
chk("源码文件数 >= 18", len(srcs) >= 18)
for p in srcs:
    rel = os.path.relpath(p, os.path.join(ROOT, "src/main/java"))
    pkg = rel.replace(os.sep, ".")[:-5]
    txt = rd(p)
    cls = os.path.basename(p)[:-5]
    chk("包名/类名 " + cls, ("package " + pkg.rsplit(".", 1)[0] + ";") in txt
        and re.search(r"(public|final)\s+(final\s+)?(class|interface|enum)\s+" + cls + r"\b", txt) is not None)

# 2. 抽象层零外部依赖（不出现 bukkit / packetevents / snakeyaml / junit）
allsrc = "\n".join(rd(p) for p in srcs) + rd(os.path.join(ROOT, "src/test/java/io/mcge/McgeSelfTest.java"))
for kw in ["org.bukkit", "io.github.retrooper", "com.github.retrooper", "org.yaml.snakeyaml", "org.junit"]:
    chk("抽象层无依赖 " + kw, kw not in allsrc)
chk("build.gradle 无外部依赖", not re.search(r"(testImplementation|implementation)\s*\(", java("build.gradle.kts")))

# 3. 协议常量：代码 <-> 协议文档 <-> config.yml
proto = java("src/main/java/io/mcge/reputation/AttestationProtocol.java")
conf  = java("src/main/resources/config.yml")
confg = java("src/main/java/io/mcge/config/McgeConfig.java")
pdoc  = doc("MCGE_NONCE_PROTOCOL.md")
for label, pat, where in [
    ("VERSION=1", r"VERSION\s*=\s*1", proto),
    ("PROTOCOL=774", r"PROTOCOL_VERSION\s*=\s*774", proto),
    ("NONCE=16", r"NONCE_LEN\s*=\s*16", proto),
    ("MAC=16", r"MAC_LEN\s*=\s*16", proto),
]:
    chk("协议常量 " + label, re.search(pat, where) is not None)
chk("config protocolVersion 774", "protocolVersion: 774" in conf)
chk("config timeoutTotalMs 5000", "timeoutTotalMs: 5000" in conf)
chk("协议文档 TTL 5s", "TTL ≤ 5s" in pdoc or "总上限 5s" in pdoc)

# 4. 三档数值：config.yml <-> McgeConfig.defaults() <-> 协议文档
pairs = [
    ("verified 3000/5/20",  r"verified:\s*\{ transactionMs: 3000, expensiveSample: 5, frames: 20 \}", conf, r"new TierProfile\(3000, 5, 20", confg),
    ("standard 1500/1/40",  r"standard:\s*\{ transactionMs: 1500, expensiveSample: 1, frames: 40 \}", conf, r"new TierProfile\(1500, 1, 40", confg),
    ("escalated 750/1/120", r"escalated:\s*\{ transactionMs: 750,\s*expensiveSample: 1, frames: 120", conf, r"new TierProfile\(750, 1, 120, 60000, 30000", confg),
]
for name, a, wa, b, wb in pairs:
    chk("数值对齐 " + name, re.search(a, wa) is not None and re.search(b, wb) is not None)
chk("minHold/silence 在文档", "60s" in pdoc and "30s" in pdoc)
chk("config minHold/silence", "minHoldMs: 60000" in conf and "silenceMs: 30000" in conf)

# 5. 8 条校验清单在实装中逐条标记
svc = java("src/main/java/io/mcge/reputation/DefaultAttestationService.java")
for i in range(1, 9):
    chk("CHECK %d 已实装" % i, ("CHECK %d:" % i) in svc)
chk("ESCALATED 迟到应答防洗白", "迟到应答防洗白" in svc)
chk("常量时间比较", "MessageDigest.isEqual" in java("src/main/java/io/mcge/reputation/MacUtil.java"))
chk("MAC 输入顺序", "version || nonce || uuid || protocolVersion || sessionId || issuedAtMs || clientTimeMs || modVersion" in java("src/main/java/io/mcge/reputation/MacUtil.java"))

# 6. 文件体系一致性
boot = doc("MCGE_BOOT.md")
dec  = doc("MCGE_DECISIONS.md")
for p in ["MCGE_BOOT.md", "MCGE_DECISIONS.md", "MCGE_GLOSSARY.md", "MCGE_SPEC.md",
          "MCGE_NONCE_PROTOCOL.md", "MCGE_API_DRAFT.md", "MCGE_BATCHES.md"]:
    chk("BOOT 索引 " + p, p in boot)
ids = re.findall(r"\*\*D(\d{3})", dec)
chk("决策编号连续唯一", ids == ["%03d" % i for i in range(1, len(ids) + 1)])
chk("SPEC 含下钻索引", "MCGE_NONCE_PROTOCOL.md" in doc("MCGE_SPEC.md"))
chk("GLOSSARY 含 D014 精确化", "D014" in doc("MCGE_GLOSSARY.md"))

print("\n== B2 静态自检: %d passed, %d failed ==" % (ok, bad))
sys.exit(1 if bad else 0)
