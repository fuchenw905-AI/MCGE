# MCGE_PROGRESS · 收工卡

> B1–B8 完成；B9 = 实机故障修复（D040 链路自证 → **D041 根因修复**），2026-12-25 已交付，待用户 `/mcge diag` 回传确认。

## 最终产物
| 文件 | 大小 | 用途 |
|---|---|---|
| `dist/MCGE-2.0.0.jar` | 114314 字节 / 96 项 | 服务端插件 → `plugins/`（**D043–D045 版**） |
| `dist/mcge-attest-1.0.0.jar` | 15870 字节 | 1.21.11 Fabric 客户端 mod → `.minecraft/mods/` |
| `MCGE_完整交付.zip` | 全套工程、文档、自检脚本、产物 | 归档 |

前置：PacketEvents 2.11.0 **Spigot 版**、Paper 1.21.11 / Java 21、Fabric Loader + Fabric API `0.141.7+1.21.11`。

## 能力清单
- **信誉层**：nonce 挑战三档 VERIFIED / STANDARD / ESCALATED；VERIFIED 只省开销不免检；`/report` 加档（60s 冷却 / 10min 去重 / 权重）→ 全量 check + 阈值 ×0.82 + 帧历史 120
- **L0 协议防火墙**：畸形包（NaN/溢出坐标/越界 face/非法实体 ID/cursor）、单包 >2 MiB、PPS >1500 熔断（5 秒窗口压制）、每秒累计 NBT >8 MiB、`PacketOrderGuard` 异常包序
- **L1/L2/L3 检测 12 类**：Fly / Speed / NoFall / Reach（真实距离 + 穿墙攻击）/ KillAura / AC / Timer / Blink / Scaffold（含穿墙放置）/ FastBreak（含 Nuker、穿墙破坏）/ NoSlow / Jesus
- **世界层**：`hasLineOfSight` + `rayTraceBlocks` 服务端独立视线；传送重置防误判
- **处罚链**：SOFT 告警+加档 → HARD 回拉 → 5 次踢 → 3 轮封；三行 reason 带案件短码；管理员广播；`/mcge status` / `case` / `vl` / `gray` / `rollback`
- **默认灰度 D**（可 `/mcge gray A` 退回；首次上线建议先 A 观察）

## B9 / D041 根因已修（当前重点：等确认）
- D040 的 `/mcge diag` 回传：`①=921 ②=0 ⑧异常=916 最近=IllegalStateException: Recursive update ⑨包型=none`
- **根因**：`SessionRegistry.bindUser` 用 `byUuid.computeIfAbsent(uuid, this::create)`，而 `create` 内部 `byUuid.put(uuid, s)` → 同一 ConcurrentHashMap 递归更新，每包抛异常被 D040 兜底吞掉 → 会话永远绑不上、检测零执行
- **已修**：`create` 纯构造；`bindUser` 改 `get` + `putIfAbsent`；补 `onUserDisconnect` 回收；`tools/verify_b9.py` 真实回归 1000 次 bindUser
- 核实 `CraftScheduler.handle → addTask` 走 AtomicReference tail，网络线程 `runTask` 排队主线程安全，非第二异常源
- **下一步：替换 jar 重启 → `/mcge diag`**，预期 ②≥1、⑧=0、⑨有包型、④观测增长

## B9 / D040 实机排查（历史）
- 现象：彗星端全功能无感、1GB 日志、零警告/踢/封
- 根因机制：PE `EventManager.callEvent` 对每个 listener 异常打 WARNING+堆栈并跳过该 listener
- 已修：解耦 `getPlayer()` → `User#getUUID`；`onPacketReceive` 整体异常兜底限流；`/mcge diag` 链路自证；网络层 ATTACK 走 KillAura 判据
- 已完成：输出回传后由 D041 精确定位
- 从 1GB 旧日志可 `grep "PacketEvents caught an unhandled exception" | head` 看异常类型交叉验证

## 验收
Actions 云端全绿；136 自测、86+54+58+48+66 静态自检全过；双端密钥一致且沿用旧值。

## 云端构建要点（若后续改动）
- 仓库 `fuchenw905-AI/MCGE`，凭据在 `/data/workspace/.gh_token`（**收工后建议 Revoke**）
- 任何 push 会触发随机密钥构建 → 必须取消 push runs，再用 `workflow_dispatch` 带 `secret_key`（从当前 dist jar 的 config.yml 读）重跑，否则双端密钥漂移
- 取回：`.build-out/*.b64` via contents API，base64 解码到 `dist/`
- 工具链：Gradle 8.10.2（服务端/自测）+ 9.8.0（客户端）、JDK 21 + 25、Loom 1.19

## 已知诚实边界
- X-Ray 不做自动封禁；ML 行为分析后置
- 客户端 mod 校验只作信誉降采样，不免检；密钥在 jar 内可逆向
- 20 秒截图是引导文案，真正证据是服务端 case 包
- 阈值是首版保守值，需按 `/mcge status` 与误报反馈调
- configuration 阶段挑战仍留 `TODO(实机核验)`，当前走 play 首帧


## D043–D045 增量（2026-12-25，云端构建成功）
- 真 OP 完全免检（L0 防火墙保留）；LP admin 组阈值 ×0.85 收紧 + 独立审计 `mcge-admin-audit.log`
- 申诉群 QQ:630601224 写入 ban reason 第二行；举报免检目标回引导语
- 修复正常跳跃误判 Fly（起跳初速 0.42 + 6 帧宽限 + 悬浮/上升门槛提高）
- 修复正常挖掘误判 FastBreak（废掉 START→FINISH 包间隔判据）
- AC 阈值接入 tight；补齐 D042 的 TICK_END / 包序放宽依赖
- 验收：141 自测全过；B6 58 / B8 66 / B9 30 / GH 48 全过；密钥沿用旧值
- 云端失败复盘：本地已改 Observation.java/PacketOrderGuard.java 未推 → CheckSuite 引用 TICK_END 编译失败；补齐后全绿


## D053（2026-12-25，云端构建成功）
- 问题：D047–D052 连续加豁免与收紧后，外挂开 Fly / 空中连跳检测不出来。
- 根因：悬浮判据要求 dy 连续静止 + predictedVy<-0.25；上升判据要求连续 10 帧上升。
  AirJump 是间歇脉冲（每次仅 5~6 帧上升），带 bob 的 Fly 会重置静止帧计数，两者都漏。
- 新增两条服务端自证判据（均受 motionExempt / verticalExempt / jumpGrace 约束）：
  (A) 重力累计偏离：累加 max(0,-predictedVy) 作为预期下降量，与实际下降(fallStartY-o.y)比；
      合法自由落体贴合 vanilla g=0.08/drag=0.98 模型，差≈0；差>2.5 判 Fly HARD。
  (B) 空中再加速脉冲：predictedVy<-0.1 且 dy>0.05 记一个脉冲，>=2 判「空中连跳」HARD。
- 验收：178 自测全过；B6 58 / B8 74 / B9 30 / GH 48 全过；密钥沿用旧值，只换服务端 jar。
- 已知代价：贴屋檐(headBlocked)、风弹冲量 1.5s、矛 1.5s、鞘翅+2s 内仍可漏检；
  后续若被利用，建议给豁免期加「只写审计日志不判罚」而非继续放宽判据。
