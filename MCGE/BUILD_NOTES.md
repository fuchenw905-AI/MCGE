# MCGE · 构建与验证说明（B2 + B3）

## 工程状态
- **抽象层**（`io.mcge.core` / `config` / `reputation` / `firewall`）：零外部依赖，可脱离服务端独立编译运行。B3 加了 `firewall` 7 文件与 `AttestationCodec`。
- **适配层**（`src/adapter/java`）：唯一依赖 PacketEvents 2.11.0 的地方，独立 `adapter` sourceSet、`compileOnly`、**不挂 `check`**。
- 目标运行时 Java 21；源码语法不依赖 21 特性，故可用低版本编译器做等价验收。

## 沙盒内的实机验收（本轮已跑通）
```bash
cd /data/workspace/MCGE
mkdir -p out
java -m jdk.compiler/com.sun.tools.javac.Main -d out \
  src/main/java/io/mcge/core/*.java \
  src/main/java/io/mcge/config/*.java \
  src/main/java/io/mcge/reputation/*.java \
  src/main/java/io/mcge/firewall/*.java \
  src/test/java/io/mcge/*.java
java -cp out io.mcge.McgeSelfTest
python3 tools/verify_b2.py
python3 tools/verify_b3.py
```
本轮结果：编译 exit 0；**69 个自测全通过**（B2 32 + B3 37）；`verify_b2` **69 项**、`verify_b3` **54 项**全通过。

沙盒限制：只有 JRE 11（无 gradle、GitHub release 资产与 Maven 仓库 403），
故用 `jdk.compiler` 模块的编译器入口做等价编译；本地环境请用下面的标准命令。
**`src/adapter/java` 未在本沙盒编译**（拿不到 PE jar），本地必须先跑 `gradle compileAdapterJava`
或 `gradle verifyAdapter` 做实机签名核验，逐项对照 `../MCGE_PE_API_核验报告.md`。

## 本地（Java 21 + Gradle）
```bash
gradle selfTest       # 或 ./gradlew selfTest / gradle check（零依赖验收）
gradle verifyAdapter  # 适配层对真实 PE 2.11.0 jar 编译，B4 前置
```
`gradle/wrapper/gradle-wrapper.properties` 已配 8.10.2；
`gradle-wrapper.jar` 未随产物提供（沙盒无法下载），本地执行一次 `gradle wrapper` 即可生成。

## 防漂移
`tools/verify_b2.py` 核对：源码包名/类名、抽象层零依赖、协议常量、三档数值、
8 条校验清单实装标记、决策编号连续性、BOOT 索引覆盖。
**改任何数值前先跑它**：协议/代码/config.yml/文档四方必须同步。

## 目录
```
src/main/java/io/mcge/core/         Verdict, Check, Frame, PlayerSession, CombatWindow, BreakerState, ViolationView
src/main/java/io/mcge/config/       McgeConfig, TierProfile
src/main/java/io/mcge/reputation/   状态机、报文、NonceStore、MacUtil、AttestationCodec、协议常量
src/main/java/io/mcge/firewall/     L0 三判据 + Budget + FrameMeta + FirewallPipeline
src/adapter/java/.../packetevents/ 唯一 PE 依赖：监听器、Dispatch 接口桩、生命周期注册
src/main/resources/config.yml       配置模板（B4 适配层解析）
src/test/java/io/mcge/             McgeSelfTest + McgeFirewallSelfTest（零依赖 main 自测）
tools/verify_b2.py / verify_b3.py  静态一致性自检
```
