package io.mcge.adapter.packetevents;

import com.github.retrooper.packetevents.event.PacketListener;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.protocol.world.Location;
import com.github.retrooper.packetevents.wrapper.play.client.*;
import io.mcge.check.CheckSink;
import io.mcge.check.CheckState;
import io.mcge.check.Observation;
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
 * 网络线程只做：提取元数据 → 纯计算判据 → setCancelled；绝不调用 Bukkit 世界 API（铁律 3）。
 *
 * B7：接入 L1/L2/L3 检测引擎（CheckSink），并把 FrameMeta 字段从真实包填充，
 * 让 L0 的畸形包 / 大 NBT / PPS 三个 check 真正由包流触发。
 */
public final class McgePacketListener implements PacketListener {

    private static final String ATTEST_CHANNEL = "mcge:attest";
    public static final long BREAKER_HOLD_MS = 5000L;
    /** 超过该字节数的自定义 payload 计入 NBT 累计预算（粗略但可证伪"暴力挂灌数据"）。 */
    private static final int NBT_LIKE_MIN = 8192;

    public static final class Stats {
        public final AtomicLong packets = new AtomicLong();
        public final AtomicLong cancelled = new AtomicLong();
        public final AtomicLong breakers = new AtomicLong();
        public final AtomicLong breakerHold = new AtomicLong();
        public final AtomicLong challenges = new AtomicLong();
        public final AtomicLong responses = new AtomicLong();
        public final AtomicLong badResponses = new AtomicLong();
        public final AtomicLong attestBytes = new AtomicLong();
        public final AtomicLong observations = new AtomicLong();
        public final AtomicLong orderCancelled = new AtomicLong();
    }

    public interface SessionResolver {
        PlayerSession resolve(Object user, Object player);
    }

    private final McgeConfig cfg;
    private final FirewallPipeline firewall;
    private final AttestationService attestation;
    private final AttestationDispatch dispatch;
    private final SessionResolver resolver;
    private final CheckSink sink;
    private final Stats stats = new Stats();
    private final Map<Object, PlayerSession> sessions = new ConcurrentHashMap<>();

    public McgePacketListener(McgeConfig cfg, FirewallPipeline firewall,
                              AttestationService attestation, AttestationDispatch dispatch,
                              SessionResolver resolver, CheckSink sink) {
        this.cfg = cfg; this.firewall = firewall; this.attestation = attestation;
        this.dispatch = dispatch; this.resolver = resolver; this.sink = sink;
    }

    public Stats stats() { return stats; }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        stats.packets.incrementAndGet();
        Object user = event.getUser();
        PlayerSession s = sessions.get(user);

        if (s == null) {
            Object player = event.getPlayer();
            if (player == null || resolver == null) return;
            s = resolver.resolve(user, player);
            if (s == null) return;                 // mcge.bypass 等豁免
            sessions.put(user, s);
            stats.challenges.incrementAndGet();
            dispatch.sendChallenge(s, attestation.issue(s, AttestationProtocol.PHASE_PLAY_RETRY));
            return;
        }

        long now = System.currentTimeMillis();
        PacketTypeCommon type = event.getPacketType();
        boolean sinkCancel = false;
        FrameMeta meta = null;

        // TODO(实机核验)：configuration 阶段 PacketType.Configuration.Client.PLUGIN_MESSAGE
        // 的 WrapperConfigClientPluginMessage 构造 / getData / getChannelName 未核验，
        // 故本版仍只走 play 首帧挑战；不猜测 API 签名。

        // ---- 信誉应答通道 ----
        if (type == PacketType.Play.Client.PLUGIN_MESSAGE) {
            WrapperPlayClientPluginMessage w = new WrapperPlayClientPluginMessage(event);
            byte[] data = w.getData();
            if (ATTEST_CHANNEL.equals(w.getChannelName())) {
                stats.attestBytes.addAndGet(data.length);
                try {
                    AttestationResponse r = AttestationCodec.decodeResponse(data);
                    if (attestation.onResponse(s, r)) stats.responses.incrementAndGet();
                } catch (AttestationCodec.CodecException e) {
                    stats.badResponses.incrementAndGet();
                    event.setCancelled(true);
                }
                return;   // 应答包不进 L0 判据链
            }
            // 其他自定义 payload：填充真实字节数 + 大包计入 NBT 预算
            meta = FrameMeta.normal(now).withRawBytes(data.length).withState(4);
            if (data.length > NBT_LIKE_MIN) meta = meta.withNbt(data.length);
        }

        // ---- 位置 / 旋转（Flying 基类统一四种包）----
        if (WrapperPlayClientPlayerFlying.isFlying(type)) {
            WrapperPlayClientPlayerFlying w = new WrapperPlayClientPlayerFlying(event);
            boolean hp = w.hasPositionChanged(), hr = w.hasRotationChanged();
            Location loc = w.getLocation();
            CheckState st = s.checkState();
            double x = hp ? loc.getX() : (st.hasLast ? st.lastX : loc.getX());
            double y = hp ? loc.getY() : (st.hasLast ? st.lastY : loc.getY());
            double z = hp ? loc.getZ() : (st.hasLast ? st.lastZ : loc.getZ());
            float yaw = hr ? loc.getYaw() : st.lastYaw;
            float pitch = hr ? loc.getPitch() : st.lastPitch;
            double dx = st.hasLast ? x - st.lastX : 0;
            double dy = st.hasLast ? y - st.lastY : 0;
            double dz = st.hasLast ? z - st.lastZ : 0;
            Observation o = Observation.movement(now, hp, hr, w.isOnGround(),
                    x, y, z, dx, dy, dz, yaw, pitch);
            stats.observations.incrementAndGet();
            sinkCancel = sink.onObservation(s, o);
            meta = FrameMeta.normal(now).withX(x).withY(y).withYaw(yaw).withState(4);
        }

        // ---- 攻击 / 交互 ----
        else if (type == PacketType.Play.Client.INTERACT_ENTITY) {
            WrapperPlayClientInteractEntity w = new WrapperPlayClientInteractEntity(event);
            int id = w.getEntityId();
            String action = String.valueOf(w.getAction());
            if (action.contains("ATTACK")) {
                stats.observations.incrementAndGet();
                sinkCancel = sink.onObservation(s, Observation.simple(Observation.Kind.SWING, now, id, action));
                s.combat().noteCombat(now);
            }
            meta = FrameMeta.normal(now).withEntityId(id).withState(4);
            if (w.getTarget().isPresent()) {
                meta = meta.withCursor(w.getTarget().get().getX(), w.getTarget().get().getY(), w.getTarget().get().getZ());
            }
        }

        // ---- 挥手 ----
        else if (type == PacketType.Play.Client.ANIMATION) {
            stats.observations.incrementAndGet();
            sinkCancel = sink.onObservation(s, Observation.simple(Observation.Kind.SWING, now, 0, null));
            meta = FrameMeta.normal(now).withState(4);
        }

        // ---- 挖掘 ----
        else if (type == PacketType.Play.Client.PLAYER_DIGGING) {
            WrapperPlayClientPlayerDigging w = new WrapperPlayClientPlayerDigging(event);
            String a = String.valueOf(w.getAction());
            Observation.Kind k = a.contains("START") ? Observation.Kind.DIG_START
                    : a.contains("FINISH") ? Observation.Kind.DIG_FINISH
                    : a.contains("CANCEL") ? Observation.Kind.DIG_CANCEL : null;
            if (!s.checkState().order.accept(w.getSequence())) {
                stats.orderCancelled.incrementAndGet();
                event.setCancelled(true);
                return;
            }
            if (k != null) {
                stats.observations.incrementAndGet();
                sinkCancel = sink.onObservation(s, Observation.simple(k, now, w.getSequence(), a));
            }
            meta = FrameMeta.normal(now).withFace(w.getBlockFaceId()).withState(4);
        }

        // ---- 放置 ----
        else if (type == PacketType.Play.Client.PLAYER_BLOCK_PLACEMENT) {
            WrapperPlayClientPlayerBlockPlacement w = new WrapperPlayClientPlayerBlockPlacement(event);
            if (!s.checkState().order.accept(w.getSequence())) {
                stats.orderCancelled.incrementAndGet();
                event.setCancelled(true);
                return;
            }
            stats.observations.incrementAndGet();
            sinkCancel = sink.onObservation(s, Observation.simple(Observation.Kind.PLACE, now, w.getSequence(), null));
            meta = FrameMeta.normal(now).withFace(w.getFaceId()).withState(4);
            if (w.getCursorPosition() != null) {
                meta = meta.withCursor(w.getCursorPosition().getX(), w.getCursorPosition().getY(), w.getCursorPosition().getZ());
            }
        }

        // ---- 能力 / 实体动作 / 窗口点击 ----
        else if (type == PacketType.Play.Client.PLAYER_ABILITIES) {
            WrapperPlayClientPlayerAbilities w = new WrapperPlayClientPlayerAbilities(event);
            sinkCancel = sink.onObservation(s,
                    Observation.simple(Observation.Kind.ABILITIES, now, w.isFlying() ? 1 : 0, null));
            meta = FrameMeta.normal(now).withState(4);
        }
        else if (type == PacketType.Play.Client.ENTITY_ACTION) {
            sinkCancel = sink.onObservation(s,
                    Observation.simple(Observation.Kind.ENTITY_ACTION, now, 0, null));
            meta = FrameMeta.normal(now).withState(4);
        }
        else if (type == PacketType.Play.Client.CLICK_WINDOW) {
            sinkCancel = sink.onObservation(s,
                    Observation.simple(Observation.Kind.WINDOW_CLICK, now, 0, null));
            meta = FrameMeta.normal(now).withState(4);
        }

        if (meta == null) meta = FrameMeta.normal(now).withState(4);

        // ---- 熔断窗口：期内所有入站包直接压制 ----
        if (s.breaker().isActive(now, BREAKER_HOLD_MS)) {
            stats.breakerHold.incrementAndGet();
            event.setCancelled(true);
            return;
        }

        // ---- L0 前置协议防火墙 ----
        FirewallPipeline.FirewallResult r = firewall.evaluate(s, meta);
        if (r.cancelPacket || sinkCancel) {
            stats.cancelled.incrementAndGet();
            event.setCancelled(true);
        }
        if (r.verdict == Verdict.BREAKER) {
            stats.breakers.incrementAndGet();
            dispatch.onBreaker(s, r.checkId);
        }
    }

    public void detach(Object user) { sessions.remove(user); }
    public Map<Object, PlayerSession> sessions() { return sessions; }
    public static String attestChannel() { return ATTEST_CHANNEL; }
    public String secretFingerprint() {
        return Integer.toHexString(cfg.attest().secret().getBytes(StandardCharsets.UTF_8).length);
    }
}
