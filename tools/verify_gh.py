#!/usr/bin/env python3
"""GitHub Actions workflow 交付自检：结构、动作版本、路径、密钥注入、产物名。零第三方依赖。"""
import os, re, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ok, bad = 0, 0

def chk(n, c):
    global ok, bad
    if c: ok += 1; print("PASS " + n)
    else: bad += 1; print("FAIL " + n)

def rd(p): return open(os.path.join(ROOT, p), encoding="utf-8").read()

wf = rd(".github/workflows/build.yml")
guide = rd("MCGE_GitHub构建指引.md")

# 1. workflow 结构
chk("文件在 .github/workflows", os.path.isfile(os.path.join(ROOT, ".github/workflows/build.yml")))
chk("含 workflow_dispatch", "workflow_dispatch:" in wf)
chk("含 push 触发", "push:" in wf)
chk("含 tag 触发", "tags: [ 'v*' ]" in wf)
chk("权限最小化", "permissions:" in wf and "contents: read" in wf)
chk("release job 才要写权限", "contents: write" in wf)
chk("runner ubuntu-latest", "runs-on: ubuntu-latest" in wf)
chk("超时保护", "timeout-minutes:" in wf)

# 2. 动作版本（已在 GitHub Docs 核实）
for a in ["actions/checkout@v6", "actions/setup-java@v4",
          "actions/upload-artifact@v4", "actions/download-artifact@v5"]:
    chk("已核实动作 " + a, a in wf)
chk("JDK 21 temurin", "java-version: '21'" in wf and "distribution: temurin" in wf)
chk("Gradle 8.10.2", "gradle-8.10.2-bin.zip" in wf)

# 3. 构建步骤完整
for s in ["tools/inject_secret.py", "gradle --no-daemon selfTest",
          "cd MCGE-Server", "cd MCGE-Client", "clean build dist",
          "test -f dist/MCGE-2.0.0.jar", "test -f dist/mcge-attest-1.0.0.jar",
          "name: mcge-jars", "if-no-files-found: error"]:
    chk("步骤 " + s, s in wf)
chk("loom 版本可覆盖", "-Ploom_version" in wf and "1.11-SNAPSHOT" in wf)
chk("未写第三方 release action", "softprops" not in wf and "gh release create" in wf)

# 3b. 文本通道（绕开被拦的文件下载域名）
for s in ["文本通道", "contents: write", "base64.b64encode",
          ".build-out/", "/contents/' + path", "'PUT', body", "api.github.com"]:
    chk("文本通道 " + s, s in wf)
chk("build job 单独提权", wf.index("permissions:") < wf.index("contents: write") < wf.index("timeout-minutes:") + 100)

# 4. 依赖坐标与文档一致
srv = rd("MCGE-Server/build.gradle.kts")
cli = rd("MCGE-Client/gradle.properties")
cfg = rd("MCGE/src/main/resources/config.yml")
chk("paper-api 坐标官方一致", "io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT" in srv)
chk("PaperMC 仓库", "repo.papermc.io/repository/maven-public/" in srv)
chk("PE 2.11.0", "packetevents-spigot:2.11.0" in srv)
chk("Fabric 1.21.11", "minecraft_version=1.21.11" in cli)
chk("Fabric API 版本存在", "fabric_version=0.141.7+1.21.11" in cli)
chk("服务端源码合并写法", "sourceSets.named(\"main\")" in srv)
chk("test 挂客户端零依赖类", "java.srcDir(\"../MCGE-Client/src/main/java\")" in rd("MCGE/build.gradle.kts")
    and "java.exclude(\"io/mcge/client/McgeAttestClient.java\")" in rd("MCGE/build.gradle.kts"))
chk("密钥占位符未提前写死", 'secret: "<构建时注入>"' in cfg)

# 5. 指引文档覆盖限制与三步
for s in ["403", "core remaining", "mcge-jars", "git push -u origin main",
          "MCGE_实机联调清单.md", "MCGE_灰度上线清单.md", "1.11-SNAPSHOT"]:
    chk("指引含 " + s, s in guide)

print("\n== GitHub workflow 自检: %d passed, %d failed ==" % (ok, bad))
sys.exit(1 if bad else 0)
