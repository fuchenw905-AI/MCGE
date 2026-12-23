# MCGE_灰度上线清单

> 灰度四段，每段可原路退回（D006）。**A 阶段原版基线零 HARD 是硬红线**，不是建议（铁律 6）。

## 前置检查
- [ ] `PacketEvents 2.11.0 Spigot` 已装且日志无兼容检查告警
- [ ] 未装 ProtocolLib / ViaVersion < 4.5（会触发 PE 兼容检查）
- [ ] 双端 `secret` 一致（`tools/inject_secret.py` 已注入）
- [ ] `/mcge gray` 返回 `A`
- [ ] LuckPerms 配好 `mcge.admin` / `mcge.bypass` / `mcge.report.weight.*`
- [ ] DiscordSRV 开好申诉频道，3 个管理能收到封禁告警

## A · 只告警（默认起步）
配置：`gray.stage: A`
动作：HARD 只 WARN，不 setback、不踢、不封；仍会加档 ESCALATED。

**验收（硬门槛）**
- 原版客户端（不装 mod）连续跑 **30 分钟**，`/mcge vl <玩家>` 的 HARD 恒为 **0**
- 装 mod 客户端档位 VERIFIED；`/report` 后立刻 ESCALATED，帧容量 120
- 控制台无「L0 熔断」刷屏；日志体积正常（50MB/天的问题不复现）
- 人为构造畸形包 / 高频包，确认 CANCEL/BREAKER **只压制、不进判决链**

不过 → 回到阈值调优，**不得进 B**。

## B · 开 setback
`/mcge gray B`
动作：HARD 立即回拉（主线程），仍不踢不封。

验收：正常跳跃/落地/骑乘/末影珍珠/鞘翅/传送/TPS 抖动下无异常回拉；
Geyser 基岩玩家与创造/旁观模式无误伤。有误报 → `/mcge gray A` 退回。

## C · 开踢
`/mcge gray C`
动作：HARD 10 分钟滑窗累计 5 次 → 踢；**不封**。

验收：踢计数不重复触发（触发后清本次滑窗）；踢 reason 带案件短码；
`/mcge case <短码>` 能查到帧快照/RTT/TPS/动作链。

## D · 开封
`/mcge gray D`
动作：7 天内踢累计 3 次 → 封，写 `source=MCGE` + 三行 reason。

验收：断连界面三行完整；第二行含「离封禁不超20秒」与 `#短码`；
申诉按短码 30 秒内判完；`/mcge rollback <分钟>` 能批量撤销并清踢计数。

## 申诉口径
- 主判据：**短码 → case 证据包**（帧快照、check、RTT/TPS、动作链）
- 20s 截图：引导 + 防旧图复用 + 防串案，**不是密码学证据**
  （服务端看不到玩家屏幕，无法验证拍摄时间；断连界面只有 reason 文本）
- 管理 `/mcge case <短码>` 出人话摘要，3 个人扛得住申诉潮

## 回滚
```
/mcge gray A          # 立刻退回只告警
/mcge rollback 60     # 撤销近 60 分钟案件并清踢计数
```
批量回滚后热关对应 check 的阈值再重新灰度。

## 定期检查
- 每秒 tick：ESCALATED 冷却（60s + 30s 静默）、举报去重清理
- 定期抽检：未被举报玩家也会走常规检测（D015）
- 每次客户端版本 / PE 版本升级，重跑 `MCGE_实机联调清单.md` 的 E 节
