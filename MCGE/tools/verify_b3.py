#!/usr/bin/env python3
"""B3 静态一致性自检：防协议/代码/配置/文档/核验报告漂移。零第三方依赖。

用法：python3 tools/verify_b3.py   （工程根 /data/workspace/MCGE 下执行）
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

mains = glob.glob(os.path.join(ROOT, "src/main/java/io/mcge/**/*.java"), recursive=True)
tests = glob.glob(os.path.join(ROOT, "src/test/java/io/mcge/**/*.java"), recursive=True)
adapter = glob.glob(os.path.join(ROOT, "src/adapter/java/**/*.java"), recursive=True)
allsrc = "\n".join(rd(p) for p in mains + tests)
adapsrc = "\n".join(rd(p) for p in adapter)

# 1. 抽象层仍然零外部依赖
for kw in ["org.bukkit", "com.github.retrooper", "io.github.retrooper", "org.yaml.snakeyaml", "org.junit"]:
    chk("抽象层无依赖 " + kw, kw not in allsrc)
chk("PE 只出现在 adapter", "com.github.retrooper" in adapsrc and "com.github.retrooper" not in allsrc)

# 2. 三类防火墙判据 + 管线 + 编解码器齐全
for f in ["MalformedPacketCheck.java", "NbtSanity.java", "PpsBreaker.java",
          "PpsBudget.java", "FrameMeta.java", "FirewallCheck.java", "FirewallPipeline.java"]:
    chk("firewall 文件 " + f, os.path.isfile(os.path.join(ROOT, "src/main/java/io/mcge/firewall", f)))
chk("AttestationCodec 存在", os.path.isfile(os.path.join(ROOT, "src/main/java/io/mcge/reputation/AttestationCodec.java")))
chk("适配层 3 文件", len(adapter) == 3)

# 3. L0 语义红线
pipe = java("src/main/java/io/mcge/firewall/FirewallPipeline.java")
chk("L0 不进判决链", "不进判决链" in pipe or "不进处罚链" in pipe)
chk("BREAKER 触发 escalate", "EscalationCause.BREAKER" in pipe)
chk("BREAKER trip 状态", "s.breaker().trip" in pipe)
chk("检查顺序 malformed→pps→nbt", pipe.index("checks.add(malformed)") < pipe.index("checks.add(pps)") < pipe.index("checks.add(nbt)"))
# 检查的是「实际调用」，不是注释里出现字样
chk("无单点直封", not re.search(r"\.kick\s*\(|BanList|dispatchCommand|setBanned|banPlayer", pipe))
mal = java("src/main/java/io/mcge/firewall/MalformedPacketCheck.java")
chk("NaN/Inf 判据", "isNaN" in mal and "isInfinite" in mal)
chk("坐标上界 30000000", "30_000_000" in mal)
pps = java("src/main/java/io/mcge/firewall/PpsBreaker.java")
chk("方差不单独判挂提示", "vanilla" in pps)
nbt = java("src/main/java/io/mcge/firewall/NbtSanity.java")
chk("合法撞车点说明", "成书" in nbt or "撞车点" in nbt)

# 4. 数值：config.yml <-> McgeConfig.defaults() <-> 自测
conf = java("src/main/resources/config.yml")
cfg  = java("src/main/java/io/mcge/config/McgeConfig.java")
st   = "\n".join(rd(p) for p in tests)
for k, v in [("maxRawBytes", "2097152"), ("maxNbtDepth", "64"),
             ("maxStringLen", "32767"), ("ppsBreaker", "1500"),
             ("nbtBytesPerSecond", "8388608")]:
    chk("config.yml " + k, k + ": " + v in conf)
chk("defaults FirewallCfg", "new FirewallCfg(2_097_152, 64, 32_767, 1500, 8_388_608L)" in cfg)
chk("自测断言阈值", "c.firewall().nbtBytesPerSecond() == 8_388_608L" in st)

# 5. Codec 与 D020 编码规则
codec = java("src/main/java/io/mcge/reputation/AttestationCodec.java")
chk("String 4 字节长度前缀", "writeInt(o, b.length)" in codec and "int n = i32()" in codec)
chk("解码不静默吞异常", "CodecException" in codec and "truncated packet" in codec)
chk("尾随字节拒绝", "trailing bytes" in codec)
chk("包大小上限", "MAX_PACKET_BYTES" in codec)
chk("D020 在协议文档", "D020" in doc("MCGE_NONCE_PROTOCOL.md") or "字节编码规则" in doc("MCGE_NONCE_PROTOCOL.md"))

# 6. 适配层只用核验报告里列出的 API
report = doc("MCGE_PE_API_核验报告.md")
for api in ["PacketListener", "PacketReceiveEvent", "PacketListenerPriority",
            "WrapperPlayClientPluginMessage", "EventManager", "TimeStampMode",
            "PacketType.Configuration.Client.PLUGIN_MESSAGE"]:
    chk("核验报告覆盖 " + api, api in report)
chk("适配层使用 getData", "getData()" in adapsrc)
chk("适配层使用 setCancelled", "event.setCancelled(true)" in adapsrc)
chk("未核验项明确标注", "TODO(实机核验)" in adapsrc and "未核验" in report)
chk("报告声明未编译适配层", "未在本沙盒编译" in report)
chk("CodeMC 仓库", "repo.codemc.io/repository/maven-releases" in report and "repo.codemc.io/repository/maven-releases" in java("build.gradle.kts"))
chk("依赖锁 2.11.0", "packetevents-spigot:2.11.0" in java("build.gradle.kts"))
chk("adapter sourceSet 不挂 check", "不挂到 check" in java("build.gradle.kts"))

# 7. 文件体系一致性
boot, dec = doc("MCGE_BOOT.md"), doc("MCGE_DECISIONS.md")
chk("BOOT 索引核验报告", "MCGE_PE_API_核验报告.md" in boot)
chk("SPEC 索引核验报告", "MCGE_PE_API_核验报告.md" in doc("MCGE_SPEC.md"))
ids = re.findall(r"\*\*D(\d{3})", dec)
chk("决策编号连续唯一", ids == ["%03d" % i for i in range(1, len(ids) + 1)])
chk("BOOT 当前 B3", "B3" in boot)

print("\n== B3 静态自检: %d passed, %d failed ==" % (ok, bad))
sys.exit(1 if bad else 0)
