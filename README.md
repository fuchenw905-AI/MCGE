# MCGE 反作弊 · 交付总览

Paper/Purpur **1.21.11** 单版本，走「信誉分级 + Netty 协议防火墙 + 两帧状态机 + 分层检测」。
**代码状态**：讨论收敛，B1–B6 产物齐备；抽象层实机验证通过，两个最终 jar 需在本地一键构建。

---

## 一句话边界

客户端校验模组**不是登录门禁**：装了且应答正确 → `VERIFIED`（只降低检测开销）；
没装 / 超时 / Geyser / 应答错 → `STANDARD`，**照样进服**。
被 `/report` 或任意告警触发 `ESCALATED`，立即撤销全部降采样，走最高检测。
密钥在客户端 jar 内必然可逆向，所以 VERIFIED **不免检、不免回拉、不免封、不作证据**。

---

## 目录

| 路径 | 内容 |
|---|---|
| `MCGE/` | 零依赖抽象层工程（core / config / reputation / firewall / schedule / verdict / render）+ PE 适配层 + 自测与静态自检 |
| `MCGE-Server/` | **服务端插件工程**，一次 build 产出 `MCGE-2.0.0.jar` |
| `MCGE-Client/` | **客户端 Fabric 1.21.11 模组工程**，产出 `mcge-attest-1.0.0.jar` |
| `dist/` | 构建产物目录（已含 `mcge-core-2.0.0.jar`） |
| `.github/workflows/build.yml` | **GitHub Actions 云端构建**（首选） |
| `MCGE_GitHub构建指引.md` | 云端构建三步与限制说明 |
| `build-all.sh` / `build-all.bat` | 本地一键构建 |
| `tools/inject_secret.py` | 双端共享密钥注入 |
| `MCGE_BOOT.md` 等 8 个 md | 决策 / 术语 / 规格 / 协议 / 接口 / 核验报告 / 批次表 |
| `MCGE_实机联调清单.md` | 本地编译与联调的核验点 |
| `MCGE_灰度上线清单.md` | A→D 灰度与回滚 |

---

## 首选：GitHub 云端构建（不用本地装环境）

沙盒侧 Maven 仓库与 GitHub 产物域名均 403，无法在这里编译或取回最终 jar；
但 **GitHub Actions 云端可访问这些仓库**。已备好 `.github/workflows/build.yml`：
把工程推到你的 GitHub 仓库，Actions 自动装 JDK 21 + Gradle 8.10.2、注入双端密钥、
跑 109 自测、构建两个 jar，并上传 artifact **`mcge-jars`**（保留 90 天）；
打 `v*` tag 还会自动发 Release，网页直接下载。

完整步骤与首次失败排查见 **`MCGE_GitHub构建指引.md`**。
（为什么我不能自己到 GitHub 构建好再递给你，该文档开头也写了实测原因。）

## 备用：本地一键构建

前置：**JDK 21**、**Gradle 8.10.2**、可访问 Maven 仓库（PaperMC / CodeMC / FabricMC）。

```bash
# Linux / macOS
chmod +x build-all.sh && ./build-all.sh

# Windows
build-all.bat

# 也可指定自己的密钥（不指定则自动生成随机密钥并同时注入双端）
MCGE_SECRET=你的密钥 ./build-all.sh
```

产物：

```
dist/MCGE-2.0.0.jar           → 服务端 plugins/
dist/mcge-attest-1.0.0.jar    → 分发客户端 .minecraft/mods/
dist/mcge-core-2.0.0.jar      → 已实机验证的纯抽象层（备用/内嵌对照）
```

服务端还需装前置：**PacketEvents 2.11.0 Spigot 版**
`https://github.com/retrooper/packetevents/releases/download/v2.11.0/packetevents-spigot-2.11.0.jar`
（或 Modrinth 的 PacketEvents 2.11.0 Spigot）。推荐另外装 LuckPerms、DiscordSRV。

客户端还需：Fabric Loader 0.20.1、Fabric API `0.141.7+1.21.11`、Java 21（PCL 自动装），
把 `mcge-attest-1.0.0.jar` 与 Fabric API 一起放进 `.minecraft/mods/`，不解压不改名。

> **密钥一致性**：服务端 `config.yml` 的 `attest.secret` 必须与客户端 mod 内 `SECRET` 一致，
> 否则两端 MAC 不同、永远拿不到 VERIFIED。`build-all.sh` 已自动处理，手动改请用 `tools/inject_secret.py`。
> 密钥可逆向（D008），请不要把任何真实凭据当密钥。

---

## 当前能力（B8 版）

**12 类检测**：Fly / Speed / NoFall / Reach（含穿墙攻击）/ KillAura / AC（连点器、箱子秒偷）/ Timer / Blink / Scaffold / FastBreak（含 Nuker、穿墙破坏）/ NoSlow / Jesus。

**完整处罚链**：SOFT → 告警 + 撤销信誉降采样；HARD → 回拉 → 10 分钟滑窗 5 次踢 → 7 天内 3 轮踢后封禁。三行封禁 reason 带案件短码，`/mcge case <短码>` 查服务端自证证据包。管理员实时收到「警告 / 回拉 / 踢出 / 封禁」广播。

**协议级防火墙**：畸形包（NaN/溢出坐标/越界 face/非法实体 ID/cursor）、单包 >2 MiB、PPS >1500 熔断（5 秒窗口内所有入站包丢弃）、每秒累计 NBT >8 MiB、异常包序（重放/倒退/超长跳变）。

**世界层**：主线程 `EntityDamageByEntityEvent` 算眼位真实距离 + `hasLineOfSight` 判穿墙攻击；`rayTraceBlocks` 判穿墙破坏/放置；传送自动重置检测状态防误判。

**`/report` 加档**：60s 冷却 / 10min 去重 / 权重，通过后进 ESCALATED（全量 check + 阈值 ×0.82 + 帧历史 120）。**VERIFIED 只省开销，不免检。**

⚠️ **默认灰度是 D（会真踢真封）**。首次上线强烈建议先 `/mcge gray A` 观察半天，确认误报可接受再 `/mcge gray D`。

`/mcge status` 看包数 / 观测数 / 结论数 / HARD / 案件 / 熔断 / 包序异常 / 三档会话分布；`/mcge gray <A|B|C|D>` 随时回退。

## 已实机验证的部分（本沙盒）

- `MCGE/` 抽象层 + 客户端零依赖 Codec/Mac **实机编译通过**
- **109 个自测全通过**：B2 信誉状态机 32、B3 L0 防火墙/编解码 37、B4 判决链/reason/证据包 33、B5 双端交叉一致性 7
- `dist/mcge-core-2.0.0.jar` 用产物 jar 本身跑通全部 109 自测
- `tools/verify_b2.py`、`verify_b3.py` 静态自检全通过

关键交叉验证：**客户端 mod 编码的应答，能被服务端真实 `DefaultAttestationService` 解出来并授予 VERIFIED**——
证明两端 Codec/Mac 逐字节一致，不会出现「装了 mod 却永远 STANDARD」。

## 需要本地实机的部分（诚实边界）

沙盒网络策略对 Maven / GitHub release 资产返回 403，拿不到 Bukkit API、PacketEvents、Fabric API 的 jar，
因此**服务端插件 jar 与客户端 mod jar 未在本沙盒编译**。工程、依赖坐标、构建脚本已备齐，
本地跑一次 `./build-all.sh` 即得最终两个 jar。
所有未经官方 javadoc 核验的 API 调用一律不写、以 `TODO(实机核验)` 标注，
按 `MCGE_PE_API_核验报告.md` 与 `MCGE_实机联调清单.md` 对照本地报错调整即可。

---

## 部署后自检

```
/mcge gray            → 当前灰度阶段，新服必须是 A
/mcge vl <玩家>        → 档位 / HARD 数 / 帧历史
/mcge case <短码>      → 申诉时查服务端自证证据包
/mcge rollback <分钟>  → 批量回滚案件并清踢计数
/report <玩家>         → 走最高检测（撤销信誉 + 加密事务 + 启用贵 check）
```

封禁 reason 三行（走 Bukkit BanList API，不 dispatch `/ban`）：

```
[MCGE] 封禁原因：Fly AC KillAura 等6项
申诉请附封禁界面截图(离封禁不超20秒)及案件号 #A1B2C3
优化反作弊是一个漫长的过程 请积极配合
```

20s 截图是**引导 + 防旧图复用 + 防串案**，服务端看不到玩家屏幕、无法密码学验证拍摄时间；
真正判据是短码 → case 包 → 帧快照/RTT/TPS/动作链。

---

## 红线速查

- 永不因没装 mod 拒绝登录；Geyser 永远 STANDARD
- L2 世界层 / Raytrace / 处罚动作必须主线程（Bukkit 世界 API 不能在网络线程读）
- PASS 才推进基线；HARD 立即 setback，坏包绝不写进 next 起点
- 除 L0 熔断外**禁止单点直封**：VL 衰减 → setback → 5 次踢 → 3 次封
- 灰度 A 阶段**原版基线零 HARD** 是硬红线，不是建议
- L0 只返回 PASS/CANCEL/BREAKER，绝不返回 SOFT/HARD

详见 `MCGE_GLOSSARY.md` / `MCGE_DECISIONS.md`。
