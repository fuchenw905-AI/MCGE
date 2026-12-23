# MCGE_NONCE_PROTOCOL · nonce 协议与 ESCALATED 撤销规则（定稿）

> 批次 B1 产物。对应 D014–D017。细节以本文件为准；术语见 `MCGE_GLOSSARY.md`。
> 定位：**信誉分级协议，不是身份认证协议**。

## 0. 红线精确化（澄清 GLOSSARY 表述）
「绝不挂 `minecraft:register`」的精确含义是：**挑战/应答不复用该通道、不把挑战塞进注册包**，避免被 `VanillaSpoofOtf` 的拦截规则连带吃掉。
通道本身的注册走标准流程（Fabric `ClientPlayNetworking` 内部会自动发 `minecraft:register`）。作弊客户端拦掉注册 → 收不到挑战 → STANDARD，**正好符合预期**，不构成安全洞。

## 1. 传输时机与通道
- 主通道：`mcge:attest`（挑战/应答）
- 可选遥测通道：`mcge:telemetry` / `mcge:telemetry_req`
- 时机：**configuration 阶段发一次 + play 首帧用同一 nonce 补发一次**
  - configuration 阶段成功 → VERIFIED 早生效
  - 超时/无应答 → play 首帧补发，再超时转 STANDARD
  - 补发**复用同一 nonce**（客户端幂等，pending 不重置）
- 待确认项：PacketEvents 2.11.0 对 configuration 阶段自定义 payload 的具体 API → **B3 适配层前实机验证，不编造签名**

## 2. 报文格式（网络字节序，定长拼接避免歧义）

### Challenge · S→C
| 字段 | 类型 | 说明 |
|---|---|---|
| version | u8 | =1 |
| phase | u8 | 0=configuration, 1=play 首帧补发 |
| nonce | u8[16] | CSPRNG 一次性 |
| issuedAtMs | i64 | epoch ms |
| protocolVersion | varInt | =774 |
| sessionId | String(UTF, ≤36) | 服务端随机，绑定本次登录 |

### Response · C→S
| 字段 | 类型 | 说明 |
|---|---|---|
| version | u8 | =1 |
| nonce | u8[16] | 回显 |
| uuid | String(36) | 玩家 UUID，统一带横线格式 |
| protocolVersion | varInt | =774 |
| sessionId | String | 回显 |
| clientTimeMs | i64 | 仅用于诊断，不作判据 |
| modVersion | String(≤16) | 校验 mod 版本 |
| mac | u8[16] | HMAC-SHA256 前 16 字节 |

**MAC 输入**（按序、无分隔、定长）：
`version || nonce || uuid || protocolVersion || sessionId || issuedAtMs || clientTimeMs || modVersion`

**字节编码规则（D020 精确化，B5 客户端 mod 必须逐字节一致）**

| 类型 | 编码 |
|---|---|
| `version` | 1 字节 u8 |
| `nonce` | 16 字节 raw（取**服务端存的 challenge** 值，不取 response 回显值） |
| `int` / varInt 值 | 4 字节大端 int（=774） |
| `long` | 8 字节大端 |
| `String` | UTF-8 字节 + **4 字节大端长度前缀**（消除变长字段歧义） |

UUID 统一带横线小写格式（36 字符）。`mac` 不参与输入；`clientTimeMs` 参与输入但只作诊断、不作判据。
实装见 `MCGE/src/main/java/io/mcge/reputation/MacUtil.java` 的 `buildInput`。

**密钥**：HMAC-SHA256 共享密钥，构建时注入 mod，服务端放 `config.yml`。
**承认的事实**：共享密钥必然在客户端 jar 里，**可被逆向**（D008 红线）。因此 VERIFIED **只省开销**，不免检、不免回拉、不免封、不作证据。伪造应答的唯一收益是省服务端开销，而 ESCALATED 会立刻把这份收益收回。

### Telemetry（可选，仅 ESCALATED 时拉）
只传**布尔与 hash 摘要**，不传文件路径、进程名、模组列表、按键原文（隐私合规）：
`inputHookOk:bool` / `focusLostRate:u8` / `localFlagBits:u32` / `suspectHash:u8[8]`
角色：**加档信号 + 辅助线索**，绝不进判决链（D009）。

## 3. 服务端状态机
```
NEW ──issueChallenge──> PENDING_CHALLENGE
  ├─ onResponse 全项通过 ──> VERIFIED
  ├─ 超时 / 校验失败 / 无应答 ──> STANDARD
  └─ 任意时刻 escalate ──> ESCALATED

VERIFIED ──escalate──> ESCALATED
STANDARD ──escalate──> ESCALATED
ESCALATED ──最短 60s + 静默 30s 冷却──> STANDARD
                                    └── 不回 VERIFIED
```
**VERIFIED 只能通过下次登录重新挑战获得**（防一次 VERIFIED 洗白）。

## 4. 校验清单（全过才 VERIFIED）
1. `version == 1`
2. nonce 在 pending 表、状态为 PENDING、未被消费
3. `issuedAtMs` 起 TTL ≤ 5s，且未超过总上限 5s
4. sessionId 与本次登录会话一致
5. uuid 与登录会话 UUID 一致
6. `protocolVersion == 774`
7. MAC 相等（常量时间比较）
8. `modVersion` 在允许集合内（灰度期可只放当前版）

任一失败 → 标记 consumed → STANDARD，**不踢、不封、不告警刷屏**，只在 debug 级留一行。

## 5. 重放 / 录放 / 伪造防护
- nonce 16 字节 CSPRNG + 绑定 sessionId + TTL 5s
- pending 表状态机：`PENDING → CONSUMED`，**一次性**
- 每会话最多 1 个活跃 challenge；补发复用同 nonce
- 每次登录重新挑战，**信誉不继承**
- `clientTimeMs` 只诊断不判据，避免客户端时钟成为攻击面
- 承认：能逆向密钥者可伪造 VERIFIED → 故 VERIFIED 无安全收益，只有性能收益

## 6. 超时与「绝不阻塞登录」
- configuration 阶段 3s、play 首帧 5s，**总上限 5s**
- 超时即转 STANDARD，放行进服；**不在 configuration 阶段死等**
- 没装 mod 的原版客户端会静默忽略未注册通道（不断连），天然兼容
- Geyser 基岩玩家永远 STANDARD

## 7. 三档数值（D008 落地）
| 项 | VERIFIED | STANDARD | ESCALATED |
|---|---|---|---|
| 事务间隔 | 3000ms | 1500ms | 750ms |
| 贵 check 采样 | 1/5 | 1（全量） | 1（全量） |
| 帧历史 | 20 帧 | 40 帧 | 120 帧 |
| L2/L3 | 降采样 | 正常 | 启用 + 留长历史 |

## 8. ESCALATED 撤销规则（D015 定死）

**触发（任一即进档）**
- 有效 `/report` 命中该玩家（已过冷却/去重/权重）
- 任意 SOFT、任意 HARD
- L0 熔断触发
- 灰度 A 阶段的 HARD 控制台告警

**立即动作**
- tier → ESCALATED，**撤销全部 VERIFIED 降采样**（上表右列）
- 加密事务、启用贵 check（L2/L3）、帧历史拉到 120
- 可选：通过 `mcge:telemetry_req` 拉一路客户端遥测
- 记 tier 变迁日志，并写进 case 证据包

**持续与退出**
- 最短持续 **60s**
- 期满后需**连续 30s 无任何告警**才开始冷却结束
- 期间出现新告警 → 重新计时
- 战斗窗口关闭不自动退出，仍按上述冷却
- 退出 → **STANDARD**，不回 VERIFIED

**举报相关**
- `/report` 触发的 ESCALATED **不受信誉层降采样影响**，即使原本 VERIFIED
- 举报冷却 60s/人、去重窗口 10min、举报者权重由 LuckPerms 组给（防刷对手）
- 「最高检测」= 撤销信誉 + 加密事务 + 启用贵 check + 留长历史，**不是降阈值直封**

## 9. 本协议明确不提供
- 不拒绝登录、不踢人、不封人
- 不证明客户端没装外挂模组（黑名单式检测不成立，见 GLOSSARY）
- 不产出可作证据的客户端画面
- 不替代 L0/L1/L2/L3 任何一层检测
