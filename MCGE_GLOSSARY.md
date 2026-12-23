# MCGE_GLOSSARY · 术语与红线（同一概念不换名）

## 术语锁定

| 词 | 唯一含义 |
|---|---|
| AC | 连点器（AutoClicker），不是 anti-cheat |
| VERIFIED | 校验 mod nonce 应答通过，仅降低检测开销 |
| STANDARD | 没装/超时/Geyser，全套默认力度 |
| ESCALATED | `/report` 或任意 SOFT/HARD 触发的最高检测档 |
| 信誉层 | nonce 挑战 + 三档 + 撤销规则，**不是登录门禁** |
| 战斗窗口 | attack/swing/受伤触发，末次战斗 +10s 关 |
| 事务时钟 | Ping/Pong RTT + `ClientTickEnd` 定 tick |
| 两帧状态机 | 累积快照 `last`→`cur`，服务端算期望再比对 |
| setback | 发带 teleport id 的位置包回拉；Confirm 前服务端忽略移动包 |
| HARD / SOFT / PASS | 硬失败（setback+VL）/ 统计告警（不进踢计数）/ 通过（推进基线） |
| case 证据包 | 服务端自证：帧快照、check、RTT/TPS、动作链、短码 |
| `#A1B2C3` | 封禁短码，写进 reason 且落证据包 |
| L0 / L1 / L2 / L3 | 协议防火墙 / 状态机 / 世界层 / 统计层 |

## 红线（碰了就翻车）

- 校验 mod 的应答/遥测**不可信**：只省开销、只作加档信号；不免检、不免回拉、不免封、不作证据
- 永不因没装 mod 拒绝登录；Geyser 永远 STANDARD
- 通道用 `mcge:attest`；**挑战/应答绝不复用 `minecraft:register`、不塞进注册包**（Wurst `VanillaSpoofOtf` 拦它）。通道注册本身走标准流程，作弊端拦掉注册只会得到 STANDARD（D014 精确化）
- L2 世界查询、Raytrace、处罚动作**必须主线程**
- PASS 才 `commit`；HARD 立即 setback 且基线不动
- 除 L0 熔断（D037 起为 5 秒窗口式压制，期内所有入站包丢弃；不是"每包判一次"）外**禁止单点直封**
- 灰度 A 阶段原版基线**零 HARD** 才能往下切
- reason 走 BanList API 写 `\n`，**不拼字符串 dispatch `/ban`**

## 明确不成立（别再捡回来）

1. **黑名单式查客户端有没有装外挂模组** — Paper 协议无 mod list 通道；Forge FML 握手只在 Forge 端；BrandPayload / 自定义通道应答全可伪造（Wurst `VanillaSpoofOtf` 把品牌改 `vanilla`、拦 `minecraft:register`、login custom query 回空 payload 是现成反例）
2. **客户端 mod 做登录门禁** — 同上；强制装 mod 会掉人、有隐私合规问题
3. **申诉「绝对准的截图」** — 断连界面只有 reason 文本，时间戳无密码学绑定；注入器毫秒级开关
4. **服务端存一份封禁那一刻的图做对照** — 服务端没有玩家画面，只有 reason 文本、时间戳、case 证据包
5. **翻译键探测 100% 确认身份** — 原版协议不存在「客户端回传翻译键解析结果」通道
6. **包间隔方差极小 = 过于完美 = 作弊** — 反了。原版 50ms tick 驱动本来就规律，方差小是 vanilla 特征；异常是「方差小 + 速率与 tick/RTT 不一致」
7. **「不信任客户端坐标」** — 语义错。客户端增量是**观测**，服务端独立物理算**期望**去证伪，不是不接收
8. **X-Ray / ESP / Freecam / NewChunks 走包层** — 不发异常包，另走统计/蜜罐
9. **任何格式指纹当长期判据** — 随客户端版本更新失效，是持续对抗

## 半成立，必须改造

| 想法 | 改成 |
|---|---|
| 大量 NBT 立刻封 | 取消包 + 熔断 + VL；定义单包字节/嵌套深度/字符串长度/每秒累计；成书/铁砧/潜影盒/命令方块是合法撞车点 |
| 高 ping 拉回 | 改挂起延迟结算：可疑事务等 Pong 再结算，高 RTT 放大 epsilon；反复回拉正常高 ping 玩家是体验灾难 |
| `/report` → 最高检测 | 定义为撤销信誉 + 提高事务频率 + 启用贵 check + 留长历史；加举报冷却/去重/权重防刷对手 |
| 握手/Login Start 指纹 | 字段自由度低，只能抓实现得糙的；弱信号，不是身份确认 |
| ML 行为分析 | 启发式优先，ML 后置；不该进第一版 |

## 成立且高价值
- Netty 前置协议防火墙：NaN/Inf、溢出坐标、非法实体 ID、越界 face/cursor、异常 NBT、非法包序、超大 payload
- PPS 熔断：单玩家 1 秒数千包直接熔断
- 运动预测 + setback：重力/摩擦/跳跃/碰撞/药水/液体 → 偏差超阈值回拉
- Raytrace + 位置历史回溯：Reach、穿墙攻击/交互
- 输入分析：AC 用 CPS 分布 + 间隔方差 + 随机性检验，统计窗口出结论

---

## B8 新增术语（D039）
- **Raytrace（服务端射线追踪）**：`Player.hasLineOfSight(Entity)` 判穿墙攻击；`World.rayTraceBlocks(eye, dir, dist)` 判穿墙交互。全部在主线程，绝不读网络线程的世界状态。
- **穿墙攻击 / 穿墙交互**：服务端独立视线判定被方块阻挡。攻击产 `Reach` HARD；破坏/放置产 `FastBreak`/`Scaffold` SOFT（保守，防自遮挡误报）。
- **包序守卫**：`PacketOrderGuard`，纯数学检查 sequence 单调性；只丢包、不告警不判罚，进 `/mcge status` 计数。
- **熔断窗口压制**：见上文 D037；B8 评估确认已等价"连接级压制"，不额外调用未核验的断连 API。
