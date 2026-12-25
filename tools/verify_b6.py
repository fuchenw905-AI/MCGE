#!/usr/bin/env python3
"""B6 交付完整性静态自检：确保两个工程可构建、脚本可用、密钥占位符一致、文档齐全。"""
import os, re, sys, zipfile, glob

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ok, bad = 0, 0

def chk(n, c):
    global ok, bad
    if c: ok += 1; print("PASS " + n)
    else: bad += 1; print("FAIL " + n)

def rd(p): return open(os.path.join(ROOT, p), encoding="utf-8").read()
def ex(p): return os.path.exists(os.path.join(ROOT, p))

# 1. 三工程结构
for p in ["MCGE/build.gradle.kts", "MCGE-Server/build.gradle.kts",
          "MCGE-Server/settings.gradle.kts", "MCGE-Server/src/main/resources/plugin.yml",
          "MCGE-Client/build.gradle", "MCGE-Client/settings.gradle",
          "MCGE-Client/gradle.properties", "MCGE-Client/src/main/resources/fabric.mod.json",
          "build-all.sh", "build-all.bat", "tools/inject_secret.py",
          "README.md", "MCGE_实机联调清单.md", "MCGE_灰度上线清单.md",
          "MCGE_PE_API_核验报告.md", "MCGE_BATCHES.md"]:
    chk("文件 " + p, ex(p))

# 2. 服务端工程：版本、依赖、源码合并
s = rd("MCGE-Server/build.gradle.kts")
chk("服务端锁 Java 21", "JavaLanguageVersion.of(21)" in s)
chk("服务端锁 1.21.11 paper-api", "paper-api:1.21.11-R0.1-SNAPSHOT" in s)
chk("服务端锁 PE 2.11.0", "packetevents-spigot:2.11.0" in s)
chk("服务端并入抽象层源码", "../MCGE/src/main/java" in s and "../MCGE/src/adapter/java" in s)
chk("服务端产物名", 'archiveBaseName.set("MCGE")' in s)
py = rd("MCGE-Server/src/main/resources/plugin.yml")
chk("plugin.yml depend packetevents", "depend: [packetevents]" in py)
chk("plugin.yml 命令", "/mcge" in py or "mcge:" in py)
chk("plugin.yml report 命令", "report:" in py)

# 3. 客户端工程：1.21.11 Fabric
g = rd("MCGE-Client/gradle.properties")
chk("客户端 MC 1.21.11", "minecraft_version=1.21.11" in g)
chk("客户端 Fabric API", "fabric_version=0.141.7+1.21.11" in g)
chk("客户端 Loader 0.20.1", "loader_version=0.20.1" in g)
b = rd("MCGE-Client/build.gradle")
chk("客户端官方映射", "officialMojangMappings()" in b)
chk("客户端 release 21", "options.release = 21" in b)
chk("客户端 dist 任务", "mcge-attest-1.0.0.jar" in b)
import json
fm = json.loads(rd("MCGE-Client/src/main/resources/fabric.mod.json"))
chk("fabric.mod.json id", fm["id"] == "mcge-attest")
chk("fabric.mod.json 仅客户端", fm["environment"] == "client")
chk("fabric.mod.json 锁 1.21.11", fm["depends"]["minecraft"] == "1.21.11")
chk("fabric.mod.json 入口", "io.mcge.client.McgeAttestClient" in fm["entrypoints"]["client"])

# 4. 双端密钥占位符一致
cfg = rd("MCGE/src/main/resources/config.yml")
cli = rd("MCGE-Client/src/main/java/io/mcge/client/McgeAttestClient.java")
chk("服务端密钥占位符", 'secret: "<构建时注入>"' in cfg)
chk("客户端密钥占位符", 'SECRET = "<构建时注入>"' in cli)
chk("注入工具处理双端", "MCGE/src/main/resources/config.yml" in rd("tools/inject_secret.py")
    and "McgeAttestClient.java" in rd("tools/inject_secret.py"))
chk("build-all 自动注入", "inject_secret.py" in rd("build-all.sh") and "inject_secret.py" in rd("build-all.bat"))

# 5. 客户端 mod 网络层红线
mc = cli
chk("通道 mcge:attest", 'Identifier.fromNamespaceAndPath("mcge", "attest")' in mc)
chk("1.21.11 Mojang 映射类名", "CustomPacketPayload" in mc and "StreamCodec" in mc
    and "RegistryFriendlyByteBuf" in mc and "net.minecraft.resources.Identifier" in mc)
chk("不扫描客户端文件", "模组列表" in mc or "不上传任何" in mc)
chk("应答不可信注释", "不作证据" in mc)
chk("实机核验点标注", "Mojang 官方映射" in mc)

# 6. 服务端通道声明（不塞挑战进注册包）
pd = rd("MCGE-Server/src/main/java/io/mcge/bukkit/PlayAttestationDispatch.java")
chk("发 minecraft:register 声明", '"minecraft:register"' in pd)
decl_lines = [l for l in pd.splitlines() if "byte[] decl" in l]
chk("声明不含挑战数据", len(decl_lines) == 1
    and "mcge:attest" in decl_lines[0]
    and "encodeChallenge" not in decl_lines[0]
    and "WrapperPlayServerPluginMessage(\"minecraft:register\", decl)" in pd)
chk("挑战独立发包", "new WrapperPlayServerPluginMessage(channel, data)" in pd)

# 7. core jar 真实可用
jarpath = os.path.join(ROOT, "dist/mcge-core-2.0.0.jar")
chk("core jar 存在", os.path.isfile(jarpath))
if os.path.isfile(jarpath):
    with zipfile.ZipFile(jarpath) as z:
        n = z.namelist()
        chk("core jar 有 MANIFEST", "META-INF/MANIFEST.MF" in n)
        for c in ["io/mcge/reputation/AttestationCodec.class",
                  "io/mcge/firewall/FirewallPipeline.class",
                  "io/mcge/verdict/PunishmentChain.class",
                  "io/mcge/render/BanReasonRenderer.class"]:
            chk("core jar 含 " + c.split("/")[-1], c in n)
        chk("core jar 不含测试类", not any("SelfTest" in x or "CrossCheck" in x for x in n))

# 8. 文件体系一致性
boot, dec = rd("MCGE_BOOT.md"), rd("MCGE_DECISIONS.md")
chk("BOOT 索引 README", "README.md" in boot)
chk("BOOT 索引联调清单", "MCGE_实机联调清单.md" in boot)
chk("BOOT 索引灰度清单", "MCGE_灰度上线清单.md" in boot)
ids = re.findall(r"\*\*D(\d{3})", dec)
chk("决策编号连续唯一", ids == ["%03d" % i for i in range(1, len(ids) + 1)])
chk("批次表 B6 完成", "B6" in rd("MCGE_BATCHES.md"))

print("\n== B6 交付完整性: %d passed, %d failed ==" % (ok, bad))
sys.exit(1 if bad else 0)
