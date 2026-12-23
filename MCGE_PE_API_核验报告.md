# MCGE_PE_API_核验报告 · PacketEvents 2.11.0（B3）

> 本文件是「**PE 签名经实机验证，不编造**」这条验收标准的落地证据。
> 核验方式：官方 Javadoc / 官方文档 / release 公告逐条比对。
> **本沙盒无法下载 PE jar（GitHub release 资产 403），因此适配层未在本沙盒编译**；
> 本地 `gradle compileAdapterJava` 才是适配层的真实编译验收。未核验项一律不写调用。

## 1. 版本事实核验

| 项 | 结论 | 来源 |
|---|---|---|
| 2.11.0 存在、专门加 1.21.11 支持 | ✅ | https://packetevents.com/blog/release-2-11-0 |
| 2.11.0 Spigot 版发布日期 2025-12-10 | ✅ | https://modrinth.com/plugin/packetevents/changelog |
| 官方 Javadoc 站点 | ✅ | https://javadocs.packetevents.com |
| 发布仓库 | CodeMC `https://repo.codemc.io/repository/maven-releases/` | https://docs.packetevents.com/getting-started |
| 依赖坐标形式 | `com.github.retrooper:packetevents-<module>:<version>`，`compileOnly` / `provided` | 同上 |
| 官方建议 | 不 bundling/shading，服务器只跑一份 PE | https://packetevents.com/faq |

注：官方 getting-started 示例版本已是 **2.12.2**；本项目按 D001 锁定 **2.11.0**（首个支持 1.21.11 的版本），坐标形式相同，只换版本号。

## 2. 已核验的 API 签名（适配层只用了这些）

### 事件与监听器
| 签名 | 来源 |
|---|---|
| `interface com.github.retrooper.packetevents.event.PacketListener` | https://javadocs.packetevents.com/com/github/retrooper/packetevents/event/PacketListener.html |
| `default void onPacketReceive(PacketReceiveEvent)` / `onPacketSend(PacketSendEvent)` / `onUserConnect` / `onUserLogin` / `onUserDisconnect` / `asAbstract(PacketListenerPriority)` | 同上 |
| `class PacketReceiveEvent extends ProtocolPacketEvent`；子类含 `PacketConfigReceiveEvent` | https://javadocs.packetevents.com/com/github/retrooper/packetevents/event/PacketReceiveEvent.html |
| `ProtocolPacketEvent.getUser()` / `getPacketType()` / `getByteBuf()` / `setCancelled(boolean)` / `getConnectionState()` / `getPlayer()` / `getPostTasks()` / `getTimestamp()` | https://javadocs.packetevents.com/com/github/retrooper/packetevents/event/ProtocolPacketEvent.html |
| `EventManager.registerListener(PacketListener, PacketListenerPriority)` | https://javadocs.packetevents.com/com/github/retrooper/packetevents/event/EventManager.html |
| `EventManager.registerListener(PacketListenerCommon)` / `registerListeners(...)` | 同上 |
| `enum PacketListenerPriority`：`LOWEST, LOW, NORMAL, HIGH, HIGHEST, MONITOR` | https://javadocs.packetevents.com/com/github/retrooper/packetevents/event/PacketListenerPriority.html |
| `PacketEvents.getAPI().getEventManager()` | https://docs.packetevents.com/registering-a-packet-listener |
| `PacketEvents.getAPI().getSettings().checkForUpdates(true).debug(false).timeStampMode(TimeStampMode.MILLIS)` | https://docs.packetevents.com/setup-when-bundling/tweaking-packetevents/ |

### 包类型枚举
| 签名 | 来源 |
|---|---|
| `PacketType.Play.Client` 含 `PLUGIN_MESSAGE`, `CLIENT_TICK_END`, `TELEPORT_CONFIRM`, `PONG`, `PLAYER_POSITION`, `PLAYER_POSITION_AND_ROTATION`, `PLAYER_ROTATION`, `PLAYER_FLYING`, `ATTACK`, `INTERACT_ENTITY`, `ANIMATION`, `CONFIGURATION_ACK`, `COOKIE_RESPONSE`, `DEBUG_PING`, `CUSTOM_CLICK_ACTION` | https://javadocs.packetevents.com/com/github/retrooper/packetevents/protocol/packettype/PacketType.Play.Client.html |
| **`PacketType.Configuration.Client.PLUGIN_MESSAGE` 存在** | https://javadocs.packetevents.com/com/github/retrooper/packetevents/protocol/packettype/PacketType.Configuration.Client.html |
| `PacketType.Configuration.Client` 另含 `CLIENT_SETTINGS, CONFIGURATION_END_ACK, COOKIE_RESPONSE, CUSTOM_CLICK_ACTION, KEEP_ALIVE, PONG, RESOURCE_PACK_STATUS, SELECT_KNOWN_PACKS` | 同上 |

> **关键结论**：configuration 阶段确有 `PLUGIN_MESSAGE`，D008 定的「configuration 发一次 + play 首帧补一次」在协议层可行。

### Wrapper
| 签名 | 来源 |
|---|---|
| `WrapperPlayClientPluginMessage(PacketReceiveEvent)` / `(String, byte[])` / `(ResourceLocation, byte[])` | https://javadocs.packetevents.com/com/github/retrooper/packetevents/wrapper/play/client/WrapperPlayClientPluginMessage.html |
| `getChannelName():String` / `setChannelName(String)` / `getData():byte[]` / `setData(byte[])`（继承自 `WrapperCommonClientPluginMessage`） | 同上 |
| `WrapperCommonClientPluginMessage` 字段含 `MAX_PAYLOAD_BYTES` | 同上 |
| `PacketWrapper` 直接子类含 `WrapperConfigClientPluginMessage`, `WrapperConfigServerPluginMessage`, `WrapperPlayServerPluginMessage`, `WrapperLoginServerPluginRequest`, `WrapperPlayClientAttack`, `WrapperPlayClientInteractEntity` | https://javadocs.packetevents.com/com/github/retrooper/packetevents/wrapper/PacketWrapper.html |
| `PacketWrapper.readNBT` / `readNBTRaw` / `readUnlimitedNBT` / `readString(int)` / `readByteArray(int)` / `getMaxMessageLength()` | 同上 |
| `WrapperPlayClientAttack(PacketReceiveEvent)` + `getEntityId()` | https://docs.packetevents.com/registering-a-packet-listener |

### 生命周期（B4 用，本批不写调用）
| 签名 | 来源 |
|---|---|
| `PacketEvents.setAPI(SpigotPacketEventsBuilder.build(this))` / `getAPI().load()` / `init()` / `terminate()` | https://docs.packetevents.com/registering-a-packet-listener |
| `PacketEvents.getAPI().getPlayerManager().sendPacket(player, packet)` / `receivePacket(...)` | https://docs.packetevents.com/sending-and-simulating-packets |
| `PacketEventsSettings` 默认值：`kickOnPacketException=true`, `kickIfTerminated=true`, `reEncodeByDefault=true`, `timestampMode=MILLIS` | https://docs.packetevents.com/setup-when-bundling/tweaking-packetevents/ |

## 3. 未核验 / 明确不写调用（B8 仍留桩）

| 项 | 状态 | 处理 |
|---|---|---|
| `WrapperConfigServerPluginMessage` 构造器与 `getChannelName/getData` | javadoc 页面取不到 | 适配层不调用；发 configuration 挑战走 `AttestationDispatch` 接口桩 |
| `WrapperConfigClientPluginMessage` 的方法签名 | 仅确认类存在 | configuration 应答解析留 `TODO(实机核验)` |
| `event.getByteBuf()` 返回 `Object`，可读字节数的取法 | Netty 实现细节，非 PE 公开 API | `FrameMeta.rawBytes` 暂取 `getData().length`，通用路径待实机 |
| `ConnectionState` 枚举常量名 | 确认 `getConnectionState()` 存在，常量名未核验 | `stateOrdinal` 用包类型粗分，B4 精化 |
| `kickOnPacketException=true` 与 MCGE 的 CANCEL 语义是否冲突 | 需实机 | B4 实测；必要时关掉，由 MCGE 自己决定压制 |
| `PacketType` 在 1.21.11 下各常量的实际 id | 需实机 | 不写死数字，一律用枚举常量比较 |

### 3.1 B8 云端实机编译结论
GitHub Actions 的 `compileJava` 对 `packetevents-spigot:2.11.0` + `paper-api:1.21.11-R0.1-SNAPSHOT` 真实编译通过，适配层使用的 `PacketTypeCommon`、`WrapperPlayClientPlayerFlying.isFlying`、`getLocation()`、`hasPositionChanged()`、`getSequence()`、`getBlockFaceId()`、`getFaceId()`、`getCursorPosition()`、`getTarget()`、`WrapperPlayServerPluginMessage(String, byte[])`、`getPlayerManager().sendPacket` 等调用**均已由编译器验证**。
B8 实机修过 2 个错误：`PacketTypeCommon` 缺 import、`byte[] data` 作用域。当前无编译错误，仅 6 条 deprecation warning（BukkitBanSink 的 `kickPlayer` / `BanList.Type.NAME`，属已知可接受）。

## 4. 沙盒限制（如实记录）
- GitHub release 资产与 Maven 仓库在沙盒内返回 403，**PE jar 拿不到**
- 沙盒只有 JRE 11 的 `jdk.compiler` 模块可用，无 gradle
- 因此：`firewall` 抽象层与 `AttestationCodec` 已**实机编译 + 69 个自测全过**；
  `src/adapter/java` **未在本沙盒编译**，需本地 `gradle compileAdapterJava` 验收

## 5. 本地实机验收清单（B4 前完成）
```bash
cd MCGE
gradle compileAdapterJava      # 适配层真实编译，暴露任何签名不符
gradle selfTest                # 抽象层 69 自测
```
若 `compileAdapterJava` 报错，按报错修正 `MCGE_PE_API_核验报告.md` 与适配层，
并追加 DECISIONS 新条目说明差异；**不得靠猜改签名**。
