# MCGE_实机联调清单 · 本地构建与联调

> 用途：本地跑 `./build-all.sh` 时按本清单逐项核验。
> 原则：**按本地编译报错修正，不靠猜改签名**；每修正一处同步 `MCGE_PE_API_核验报告.md` 并追加 DECISIONS 条目。

## A. 环境

| 项 | 要求 |
|---|---|
| JDK | 21（两个工程 toolchain 都锁 21） |
| Gradle | 8.10.2（wrapper 属性已配，`gradle wrapper` 可生成 jar） |
| 网络 | PaperMC / CodeMC / FabricMC / Maven Central 可访问 |
| 前置插件 | PacketEvents **2.11.0 Spigot 版** 装进 `plugins/` |

```bash
java -version
gradle -v
./build-all.sh          # 或 build-all.bat
```

## B. 服务端 `MCGE-Server` 编译核验点

1. `io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT` 坐标是否可解析
   → 若版本名不同，用 `repo.papermc.io` 的 metadata 查实际版本再改 `build.gradle.kts`
2. `com.github.retrooper:packetevents-spigot:2.11.0` 是否可解析（CodeMC releases）
3. `../MCGE/src/main/java` 与 `../MCGE/src/adapter/java` 已并入 sourceSets，
   若报「找不到 io.mcge.config.McgeConfig」，检查相对路径
4. `WrapperPlayServerPluginMessage(String, byte[])` 构造器（已核验存在于 PacketWrapper 子类列表，
   但构造器签名未在 javadoc 单独核验）→ 若报错，对照 `MCGE_PE_API_核验报告.md` §2 修正
5. `PacketEvents.getAPI().getPlayerManager().sendPacket(player, packet)`（官方 docs 已核验）
6. `Bukkit.getBanList(BanList.Type.NAME).addBan(name, reason, (Date) null, "MCGE")` 的 4 参重载
   → 若 Paper 1.21.11 改成其它重载，按报错调整，**保持不 dispatch /ban**

## C. 客户端 `MCGE-Client` 编译核验点

1. `fabric-loom` 版本能否识别 Minecraft 1.21.11
   → 不行则把 `gradle.properties` 的 `loom_version` 升到 `1.11-SNAPSHOT`（已在该文件注释标明）
2. `mappings loom.officialMojangMappings()` 可解析；若改用 Yarn，
   把 `yarn_mappings` 换成 1.21.11 对应 build 号
3. `fabric_version=0.141.7+1.21.11` 可解析
4. **`PacketCodec.of(Writer, Reader)` 签名** → 1.20.5+ 标准模式，若 1.21.11 有变按报错调整
5. **`PayloadTypeRegistry.playS2C()/playC2S().register(...)`** 是否存在
6. **`ClientPlayNetworking.registerGlobalReceiver(Id, handler)`** 的 handler 签名（本版用 `(payload, context)`）
7. **`ClientPlayNetworking.canSend(Id)` / `send(payload)`** 是否存在
8. `Identifier.of("mcge","attest")` 是否存在（1.21 起替代 `new Identifier(...)`）
9. `Minecraft.getInstance().getUser().getProfileId()` 能否拿到 UUID（官方映射）

> 协议与算法层不需要核验：`AttestCodec` / `AttestMac` 已与服务端做过 **7 项双端交叉一致性自测**，
> 且「客户端应答 → 服务端真实状态机 → VERIFIED」已实机跑通。

## D. 通道协商联调（最可能出问题的一处）

Fabric 客户端的 `canSend()` 依赖服务端声明通道。服务端插件在发挑战前会先发
`minecraft:register`（内容 `mcge:attest\0mcge:telemetry\0mcge:telemetry_req`），
这只是通道声明，**不是把挑战塞进注册包**（符合 D014 精确化后的红线）。

联调时按顺序检查：
1. 客户端日志里 Fabric 是否记载收到 `minecraft:register`
2. `/mcge vl <玩家>` 看档位：装了 mod 且成功 → `VERIFIED`；否则 `STANDARD`
3. 若始终 `STANDARD`：
   - 先确认双端 `secret` 一致（`tools/inject_secret.py` 已保证）
   - 再看客户端是否收到 `mcge:attest` 挑战（临时开 debug 日志）
   - 最后检查 `canSend()`；若为 false，需要把声明挪到 configuration 阶段
     （对应 `WrapperConfigServerPluginMessage`，其构造器**未核验**，见核验报告 §3）
4. 注意：`minecraft:register` 也可能被 `VanillaSpoofOtf` 之类拦掉，
   结果只是拿不到 VERIFIED → 回 STANDARD，**不影响进服**，这是设计内行为

## E. 联调通过判据

- [ ] 原版客户端（不装 mod）能正常进服，档位 STANDARD
- [ ] 装 mod 的客户端能进服，档位 VERIFIED，`/mcge vl` 显示帧容量 20
- [ ] `/report` 后档位立刻 ESCALATED，帧容量 120
- [ ] 60s + 30s 静默后回 STANDARD，**不回 VERIFIED**
- [ ] 灰度 A 下原版客户端跑 30 分钟，`/mcge vl` 的 HARD 恒为 0（铁律 6）
- [ ] 触发人为畸形包 / 高频包，验证 CANCEL/BREAKER 只压制不踢不封
- [ ] 三行 reason 在断连界面完整显示，短码可用 `/mcge case` 查到

## F. 每批收尾固定动作

追加 `MCGE_DECISIONS.md` 新条目（只增不改）→ 更新 `MCGE_BOOT.md` 状态 →
同步 `MCGE_SPEC.md` → 术语/红线变化才动 `MCGE_GLOSSARY.md`。

---

## G. B8 补强项（云端已编译通过，实机只需观察）
- **穿墙攻击**：`EntityDamageByEntityEvent` → `Player.hasLineOfSight(Entity)`，视线被阻且距离 >1.5 → `Reach` HARD
- **穿墙交互**：`rayTraceBlocks` 从眼位到方块中心，先命中别的方块 → `FastBreak`/`Scaffold` SOFT（保守，避免自遮挡误报；贴身 ≤1.5 不判）
- **异常包序**：`PacketOrderGuard` 检查 PlayerDigging / PlayerBlockPlacement 的 sequence 单调性，重放/倒退/>64 跳变直接丢包，进 `/mcge status` 的「包序异常」计数，不进处罚链
- **PPS 熔断连接级压制评估**：当前为 5 秒窗口内 `setCancelled(true)` 丢弃全部入站包，等价于服务端不执行任何客户端动作，已达成"压制"目标。未调用 PE 的关闭连接类未核验 API，避免断连后无法采集证据；如需硬断连，可在实机核验 `User.closeConnection()` 签名后补，风险是丢掉案件证据链。
- **待观察**：`/mcge status` 的「包序异常」若对原版客户端持续非零，说明序列跨包型共享假设不成立，需把守卫改成按包型分别计数。

