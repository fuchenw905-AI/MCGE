# MCGE_SPEC · 完整规格（细节查这里）

> 入口见 `MCGE_BOOT.md`；决策理由见 `MCGE_DECISIONS.md`；术语红线见 `MCGE_GLOSSARY.md`。
> 事实变更时更新本文件并附对应决策编号。
> **下钻索引**：nonce 报文/状态机/撤销规则 → `MCGE_NONCE_PROTOCOL.md`；接口草图与配置键 → `MCGE_API_DRAFT.md`；产物批次 → `MCGE_BATCHES.md`；PE 2.11.0 API 核验 → `MCGE_PE_API_核验报告.md`；构建命令 → `MCGE/BUILD_NOTES.md`。（D014–D026）

## 1. 平台与底座
- 服务端：Paper / Purpur **1.21.11**，协议 774，Java 21；**不做多版本适配**
- 包层：PacketEvents **2.11.0 Spigot 版**（必须 spigot，别下 velocity/bungee/fabric 包）
- 构建/存储：Gradle 起步；配置 YAML，违规记录 SQLite（后期可切 MySQL）
- 客户端校验 mod：**1.21.11 Fabric**，装进服主分发的客户端，不强制其他客户端

## 2. 分层架构（信号与判决分离）

| 层 | 内容 | 线程 |
|---|---|---|
| 信誉层 | nonce 挑战 / 三档 / 撤销规则 | 网络线程 |
| L0 协议防火墙 | 畸形包、PPS 熔断、NBT 校验 → 取消/熔断，不进处罚链 | 网络线程 |
| L1 事务时钟 + 两帧状态机 | Timer、Blink、固定指纹、sequence=0 | 网络线程 |
| L2 世界层 | 运动预测、GroundSupport、Raytrace、Reach/Velocity | **主线程晚一拍** |
| L3 统计层 | AC(连点器)、KillAura 转头分布、行为启发式 → 只出 SOFT | 主线程/异步 |
| 调度层 | 战斗窗口 / `/report` 加档 / 定期抽检 / 信誉降采样 | — |
| 判决层 | VL 衰减 → setback → 5 次踢 → 3 次封；除熔断外禁止单点直封 | 主线程 |
| 证据层 | case id 自证 + nonce 短码 + 批量回滚 + 三行 reason | — |

**L2 必须主线程**：Bukkit 世界 API 不能在网络线程读，否则并发撕裂 → 旧方块 → 误判 → 误封链条。Raytrace 同样。

## 3. 信誉层（新路线核心）

```
入服 → 服务端发一次性 nonce 挑战
     → 校验 mod 绑定 nonce + UUID + 协议版本算应答
     → 正确: VERIFIED / 错或超时: STANDARD / 从不拒绝登录
```

| 档 | 触发 | 力度 |
|---|---|---|
| VERIFIED | 挑战通过 | 事务 1500→3000ms、贵 check 采样 1/5、帧历史 40→20 |
| STANDARD | 没装/超时/Geyser | 全套（原定） |
| ESCALATED | `/report` 或任意 SOFT/HARD | 撤销信誉 + 提高事务频率 + 启用贵 check + 留更长帧历史 |

- 挑战时机：configuration 阶段发一次 + play 首帧补一次
- 超时 3~5s 自动转 STANDARD，**绝不阻塞登录**
- 独立通道 `mcge:attest`，**绝不挂 `minecraft:register`**
- 密钥在客户端 jar 里必可逆向 → **VERIFIED 只省开销，不免检、不免回拉、不免封**
- Geyser 基岩玩家永远装不了 Java mod，直接 STANDARD
- `/report`「最高检测」= 撤销信誉 + 加密事务 + 启用贵 check + 留长历史，**不是降阈值直封**；需举报冷却/去重/举报者权重防刷对手
- 校验 mod 兼客户端反作弊：只作**加档信号 + 额外遥测源**，上报内容不可信，不作证据；拦掉上报视同没装

### 客户端 mod 规格（1.21.11 Fabric）
装法：丢进分发客户端 `.minecraft/mods/`，与 Fabric API 同目录，不解压不改名。
- 只做 nonce 应答 + 轻量本地遥测上报
- 答错 / 超时 / 被拦 = 视同没装 = STANDARD，链路天然闭合
- ESCALATED 时服务端可额外拉一路遥测

### B8 实装状态（D038/D039）
适配层已在 GitHub Actions 云端**真实编译通过**（`compileJava` 对 PE 2.11.0 / paper-api 1.21.11 全绿），不再是"沙盒未编译"状态。

## 4. 核心检测模型
- **事务时钟**：Ping/Pong 测 RTT + `ClientTickEnd` 定 tick 边界；RTT 只用于排除网络抖动、判定 setback 窗口；事务低频常开 + 可疑窗口加密
- **两帧权威状态机**：累积状态快照（四种 MovePlayer 子类 `Pos`/`PosRot`/`Rot`/`StatusOnly` 只是增量写入），服务器按原版物理算「这一帧应该是什么」再比对
- **PASS 才推进基线**；HARD 立即 setback，基线不推进（坏包绝不写进 next 起点）
- 1.21.11 原生支持：发带 teleport id 的位置包后，收到匹配 Confirm Teleportation 前服务端忽略后续所有移动包
- **判据修正**：包间隔方差极小是 vanilla 特征，不能单独判挂；异常是「方差小 + 速率与 tick/RTT 不一致」
- **表述修正**：不是「不信任客户端坐标」，是用客户端增量当观测、服务端独立物理算期望去证伪

## 5. 战斗窗口与处罚链
- 触发：收到 attack / swing / 玩家受伤即开窗；末次战斗行为 +10s 关闭
- 窗口内时钟低频常开、可疑加密（Blink 探测需静默前就有时钟）
- HARD **10 分钟滑窗衰减**计数 → 5 次踢 → **7 天内**踢累计 3 次封禁
- SOFT 不进踢计数
- 无事前人工复核（管理只有 3 人），事后申诉；新服其他人不可信
- 灰度：A 只告警（原版基线**零 HARD** 是硬门槛）→ B 开 setback → C 开踢 → D 开封，每段可原路退回
- 批量回滚：按展示名 + 时间段撤销封禁并热关对应 check

## 6. 封禁 reason（三行，最终格式）
```
[MCGE] 封禁原因：Fly AC KillAura 等6项
申诉请附封禁界面截图(离封禁不超20秒)及案件号 #A1B2C3
优化反作弊是一个漫长的过程 请积极配合
```
- `AC` = 连点器；展示名受控枚举去重、按次数降序、最多 6 项 + `等N项`
- `#A1B2C3` 短码：封禁瞬间生成，写 reason 同时落 case 证据包；管理 `/mcge case A1B2C3`
- 走 **Bukkit BanList API** 直接写 `source=MCGE` + `\n`，**不拼字符串 dispatch `/ban`**；原版无颜色码
- 第二/三行进 `config.yml` 可热改；三行总长建议 ≤140 字符，否则 UI 截断会挤掉申诉行
- **诚实边界**：服务端看不到玩家屏幕，无法密码学验证截图拍摄时间。20s 截图是**引导 + 防旧图复用 + 防串案**，判据仍是短码 → case 包 → 帧快照/RTT/TPS/动作链

## 7. 辅助插件与地址

**必需 · 服务端**
- PacketEvents 2.11.0 Spigot：`https://github.com/retrooper/packetevents/releases/download/v2.11.0/packetevents-spigot-2.11.0.jar`

**必需 · 客户端（装进服主分发的客户端）**
- Fabric Loader 0.20.1 + MC 1.21.11 + Java 21（PCL 自动装）
- Fabric API `0.141.7+1.21.11`：`https://modrinth.com/mod/fabric-api/versions`
- MCGE 校验 mod（后续出 jar）

**推荐**
- LuckPerms（权限 + 举报者权重）：`https://modrinth.com/plugin/luckperms`
- DiscordSRV（申诉频道 + 封禁告警推给 3 个管理）：`https://modrinth.com/plugin/discordsrv`

**可选**
- Geyser（有基岩玩家时）：`https://modrinth.com/plugin/geyser`

**明确别装**
- ProtocolLib（PE 2.11.0 遇 <5.0 触发兼容检查禁用检测）
- ViaVersion < 4.5（同理）
- 外部 /report 插件（MCGE 内置）
- LiteBans（小服走原版封禁，以后大了再切）

## 8. 版本范围
| 版 | 范围 |
|---|---|
| 第一版 | 信誉层 + L0 Netty 防火墙（顺带解决日志膨胀与压制力） |
| 第二版 | L2 运动预测 / Raytrace（工程量最大但最值） |
| 第三版 | L3 统计层（AC、KillAura 转头分布、行为启发式） |

### 4.1 检测清单（B8，12 类受控展示名）
`CheckSuite` 纯数学 + `CheckState` 每玩家滑窗；网络层 `Observation` 与主线程 Bukkit 事件双路输入。
Fly / Speed / NoFall / Reach（真实距离 + 穿墙攻击）/ KillAura（CPS + 多目标切换 + 转头分布）/ AC（CPS + 间隔方差联合判据）/ Timer / Blink / Scaffold（含穿墙放置）/ FastBreak（含 Nuker、穿墙破坏）/ NoSlow / Jesus。
判据抑制：SOFT 4s、HARD 1.5s，且**按判决级别分开记账**（否则 SOFT 会挡住后续升级的 HARD）。
信誉调度：VERIFIED 丢弃 SOFT 降采样；ESCALATED 全量 + 阈值 ×0.82 + 帧历史 120。

### 4.2 协议级防火墙补充
`PacketOrderGuard` 校验 PlayerDigging / PlayerBlockPlacement 的 sequence 单调性，重放/倒退/超 64 跳变直接丢包（不进处罚链）。PPS 熔断为 5 秒窗口内丢弃全部入站包的连接级压制。

## 9. 下一步待办
**B1–B6 全部完成**，总交付说明见 `README.md`。
- 抽象层 + 双端 Codec/Mac：实机编译、**109 自测全过**；`dist/mcge-core-2.0.0.jar` 已产出并用自身跑通全部自测（D031）
- 服务端插件工程 `MCGE-Server/`、客户端 mod 工程 `MCGE-Client/`：源码、依赖坐标、构建脚本齐备
- **未在本沙盒编译**：沙盒对 PaperMC / CodeMC / FabricMC / release 资产统一 403，拿不到 Bukkit API / PE / Fabric API 的 jar（D032）

**本地第一步**：`./build-all.sh`（或 `build-all.bat`），产出 `dist/MCGE-2.0.0.jar` 与 `dist/mcge-attest-1.0.0.jar`；报错按 `MCGE_实机联调清单.md` 调整并回填 `MCGE_PE_API_核验报告.md`。
**本地第二步**：按 `MCGE_灰度上线清单.md` 从 A 段起步，**原版基线零 HARD** 是进 B 的硬门槛（铁律 6）。
