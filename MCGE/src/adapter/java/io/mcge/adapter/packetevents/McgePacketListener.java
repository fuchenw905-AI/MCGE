package io.mcge.adapter.packetevents;

import com.github.retrooper.packetevents.event.PacketListener;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPluginMessage;
import io.mcge.config.McgeConfig;
import io.mcge.core.PlayerSession;
import io.mcge.core.Verdict;
import io.mcge.firewall.FirewallPipeline;
import io.mcge.firewall.FrameMeta;
import io.mcge.reputation.AttestationCodec;
import io.mcge.reputation.AttestationProtocol;
import io.mcge.reputation.AttestationResponse;
import io.mcge.reputation.AttestationService;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 唯一触碰 PacketEvents 的监听器（D016）。
 *
 * 本文件出现的每一个 PE 类型与方法都在 `MCGE_PE_API_核验报告.md` 中有官方来源；
 * 未核验的 API（如 configuration 阶段 wrapper 的构造/getData、ByteBuf 长度读取）
 * 一律不写调用，以 `TODO(实机核验)` 标注，留待本地实机补齐。
 *
 * 线程：PE 的 PacketReceiveEvent 在网络线程触发，因此这里只做
 * 「提取元数据 → 纯计算判据 → setCancelled」，绝不调用 Bukkit 世界 API（铁律 3）。
 *
 * D037：熔断改为窗口式压制，并在包流中记录运行统计，供 /mcge status 观测。
 */
public final class McgePacketListener implements PacketListener {

    private static final String ATTEST_CHANNEL = "mcge:attest";

    /** 熔断窗口：期内所有入站包直接丢弃，不重复判据/告警/加档。 */
    public static final long BREAKER_HOLD_MS = 5000L;

    /** 运行统计（纯计数，无日志），避免"到底跑没跑"只能靠猜。 */
    public static final class Stats {
        public final AtomicLong packets = new AtomicLong();
        public final AtomicLong cancelled = new AtomicLong();
        public final AtomicLong breakers = new AtomicLong();
        public final AtomicLong breakerHold = new AtomicLong();
        public final AtomicLong challenges = new AtomicLong();
        public final AtomicLong responses = new AtomicLong();
        public final AtomicLong badResponses = new AtomicLong();
        public final AtomicLong attestBytes = new AtomicLong();
    }

    /** 惰性会话解析边界：适配层不认识 Bukkit 类型，用 Object 传递，由 Bukkit 侧实现。 */
    public interface SessionResolver {
        /** user = PE User；player = ProtocolPacketEvent.getPlayer()（已核验，早期可能为 null）。 */
        PlayerSession resolve(Object user, Object player);
    }

    private final McgeConfig cfg;
    private final FirewallPipeline firewall;
    private final AttestationService attestation;
    private final AttestationDispatch dispatch;
    private final SessionResolver resolver;
    private final Stats stats = new Stats();

    /** 以 PE 的 User 对象为 key；User 由 event.getUser() 提供（已核验）。 */
    private final Map<Object, PlayerSession> sessions = new ConcurrentHashMap<>();

    public McgePacketListener(McgeConfig cfg, FirewallPipeline firewall,
                              AttestationService attestation, AttestationDispatch dispatch,
                              SessionResolver resolver) {
        this.cfg = cfg;
        this.firewall = firewall;
        this.attestation = attestation;
        this.dispatch = dispatch;
        this.resolver = resolver;
    }

    public Stats stats() { return stats; }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        stats.packets.incrementAndGet();
        Object user = event.getUser();
        PlayerSession s = sessions.get(user);

        // 首次看到该连接：惰性建立会话并在 play 首帧发出挑战（D008 的 play 首帧路径）。
        // 不用 Bukkit 事件猜测时机，由真实包驱动，避免漏发或重复发。
        if (s == null) {
            Object player = event.getPlayer();
            if (player == null || resolver == null) return;
            s = resolver.resolve(user, player);
            if (s == null) return;                 // mcge.bypass 等豁免
            sessions.put(user, s);
            stats.challenges.incrementAndGet();
            dispatch.sendChallenge(s, attestation.issue(s, AttestationProtocol.PHASE_PLAY_RETRY));
            return;                                 // 首帧只做绑定与挑战，不进 L0 判据
        }

        // ---- 信誉应答通道（play 阶段，已核验 WrapperPlayClientPluginMessage） ----
        if (event.getPacketType() == PacketType.Play.Client.PLUGIN_MESSAGE) {
            WrapperPlayClientPluginMessage wrapper = new WrapperPlayClientPluginMessage(event);
            if (ATTEST_CHANNEL.equals(wrapper.getChannelName())) {
                byte[] data = wrapper.getData();
                stats.attestBytes.addAndGet(data.length);
                try {
                    AttestationResponse r = AttestationCodec.decodeResponse(data);
                    if (attestation.onResponse(s, r)) stats.responses.incrementAndGet();
                } catch (AttestationCodec.CodecException e) {
                    // 明确拒绝坏包，不静默吞异常；不踢不封，仅取消该包
                    stats.badResponses.incrementAndGet();
                    event.setCancelled(true);
                }
                return;   // 应答包不进 L0 判据链
            }
        }

        // TODO(实机核验)：configuration 阶段的 PacketType.Configuration.Client.PLUGIN_MESSAGE
        // 需要 WrapperConfigClientPluginMessage 的 getData()/getChannelName()，构造与方法签名
        // 尚未在官方 javadoc 核验，故此处不写调用。本地实机核验后补齐。

        // ---- 熔断窗口：窗口内直接压制，不再走管线 / 不再打 warning ----
        if (s.breaker().isActive(System.currentTimeMillis(), BREAKER_HOLD_MS)) {
            stats.breakerHold.incrementAndGet();
            event.setCancelled(true);
            return;
        }

        // ---- L0 前置协议防火墙 ----
        FrameMeta meta = extractMeta(event, wrapperOrNull(event));
        FirewallPipeline.FirewallResult r = firewall.evaluate(s, meta);
        if (r.cancelPacket) {
            stats.cancelled.incrementAndGet();
            event.setCancelled(true);
        }

        // CANCEL / BREAKER 均不进处罚链；BREAKER 已由 FirewallPipeline 内部
        // trip BreakerState 并 escalate(BREAKER)，此处不做 kick / ban（铁律 5）。
        if (r.verdict == Verdict.BREAKER) {
            stats.breakers.incrementAndGet();
            dispatch.onBreaker(s, r.checkId);
        }
    }

    /** 由 Bukkit 侧在玩家退出时调用，回收会话。 */
    public void detach(Object user) { sessions.remove(user); }

    public Map<Object, PlayerSession> sessions() { return sessions; }

    /**
     * 从事件提取 L0 元数据。
     * 已知限制：event.getByteBuf() 返回 Object，其可读字节数的取法属 Netty 层实现细节，
     * 未在 PE 官方 API 中核验 → 非 PLUGIN_MESSAGE 包 rawBytes 暂用保守默认值 64；
     * 因此 MalformedPacketCheck 的坐标/实体 ID/NBT 判据当前不会由包流触发（诚实边界）。
     */
    private FrameMeta extractMeta(PacketReceiveEvent event, WrapperPlayClientPluginMessage pm) {
        long now = System.currentTimeMillis();
        int raw = pm != null ? pm.getData().length : 64;
        // stateOrdinal：0=handshake 1=status 2=login 3=configuration 4=play
        // getConnectionState() 已核验存在，但枚举常量名未核验 → 用包类型粗分，实机时精化
        int state = event.getPacketType() == PacketType.Configuration.Client.PLUGIN_MESSAGE ? 3 : 4;
        return FrameMeta.normal(now).withRawBytes(raw).withState(state);
    }

    private WrapperPlayClientPluginMessage wrapperOrNull(PacketReceiveEvent event) {
        if (event.getPacketType() != PacketType.Play.Client.PLUGIN_MESSAGE) return null;
        return new WrapperPlayClientPluginMessage(event);
    }

    /** 通道名常量供 B5 客户端 mod 对照。 */
    public static String attestChannel() { return ATTEST_CHANNEL; }

    /** secret 仅用于本地诊断输出，不外泄（键可逆向是已知事实，D008）。 */
    public String secretFingerprint() {
        return Integer.toHexString(cfg.attest().secret().getBytes(StandardCharsets.UTF_8).length);
    }
}
