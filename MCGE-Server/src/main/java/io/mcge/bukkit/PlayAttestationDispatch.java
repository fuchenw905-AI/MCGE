package io.mcge.bukkit;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPluginMessage;
import io.mcge.adapter.packetevents.AttestationDispatch;
import io.mcge.adapter.packetevents.McgePacketListener;
import io.mcge.core.PlayerSession;
import io.mcge.reputation.AttestationChallenge;
import io.mcge.reputation.AttestationCodec;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/**
 * 挑战发送实现。
 *
 * 只用 `MCGE_PE_API_核验报告.md` 已核验的 API：
 *   `WrapperPlayServerPluginMessage(String, byte[])`、`PacketEvents.getAPI().getPlayerManager().sendPacket(player, packet)`
 *
 * 【实机取舍】协议 D008 写的是「configuration 阶段发一次 + play 首帧补一次」。
 * `WrapperConfigServerPluginMessage` 的构造器未在官方 javadoc 核验，
 * 因此本版以 **play 首帧为主路径**：挑战在进入 play 后立刻发出，
 * VERIFIED 生效略晚（几十毫秒），但正确性不变——超时/无应答一律 STANDARD，从不拒绝登录。
 * configuration 阶段的可选优化留 `TODO(实机核验)`，本地核实 API 后再补，不猜签名。
 */
public final class PlayAttestationDispatch implements AttestationDispatch {

    private final String channel;
    private final SessionRegistry registry;
    private final McgePlugin plugin;
    /** D037：告警限流，防止任何意外路径下每包打一条 warning 撑爆日志。 */
    private final java.util.Map<java.util.UUID, Long> lastAlert = new java.util.concurrent.ConcurrentHashMap<>();

    public PlayAttestationDispatch(McgePlugin plugin, String channel, SessionRegistry registry) {
        this.plugin = plugin;
        this.channel = channel;
        this.registry = registry;
    }

    @Override
    public void sendChallenge(PlayerSession s, AttestationChallenge c) {
        byte[] data = AttestationCodec.encodeChallenge(c);
        Player p = Bukkit.getPlayer(s.uuid());
        if (p == null || !p.isOnline()) return;
        // 发包必须在主线程调度（Bukkit 线程边界）；PE 的 sendPacket 已核验
        Bukkit.getScheduler().runTask(plugin, () -> {
            // 先发 minecraft:register 声明服务端通道，让 Fabric 客户端的 canSend() 成立。
            // 这只是通道协商，不是把挑战塞进注册包（符合 D014 精确化后的红线）；
            // 原版客户端会静默忽略未注册通道，不会断连。
            byte[] decl = ("mcge:attest\0mcge:telemetry\0mcge:telemetry_req").getBytes(java.nio.charset.StandardCharsets.UTF_8);
            PacketEvents.getAPI().getPlayerManager().sendPacket(p,
                    new WrapperPlayServerPluginMessage("minecraft:register", decl));
            WrapperPlayServerPluginMessage packet = new WrapperPlayServerPluginMessage(channel, data);
            PacketEvents.getAPI().getPlayerManager().sendPacket(p, packet);
        });
    }

    @Override
    public void requestTelemetry(PlayerSession s) {
        // ESCALATED 时可选拉一路客户端遥测；只作加档信号，不作证据（D009）。
        // 通道 `mcge:telemetry_req` 由 B5 客户端 mod 监听；服务端不依赖回传。
        Player p = Bukkit.getPlayer(s.uuid());
        if (p == null || !p.isOnline()) return;
        Bukkit.getScheduler().runTask(plugin, () -> {
            WrapperPlayServerPluginMessage req =
                    new WrapperPlayServerPluginMessage("mcge:telemetry_req", new byte[0]);
            PacketEvents.getAPI().getPlayerManager().sendPacket(p, req);
        });
    }

    @Override
    public void onBreaker(PlayerSession s, String checkId) {
        // 熔断只做告警，不进判决链、不踢不封（铁律 5）；加档已由 FirewallPipeline 完成
        long now = System.currentTimeMillis();
        Long last = lastAlert.get(s.uuid());
        if (last == null || now - last > McgePacketListener.BREAKER_HOLD_MS) {
            plugin.getLogger().warning("[MCGE] L0 熔断: " + s.uuid() + " / " + checkId
                    + "（5 秒内入站包全部丢弃）");
            lastAlert.put(s.uuid(), now);
        }
        requestTelemetry(s);
    }

    // TODO(实机核验，可选优化)：configuration 阶段 WrapperConfigServerPluginMessage 构造与发送
}
