package io.mcge.adapter.packetevents;

import com.github.retrooper.packetevents.event.PacketListener;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.protocol.player.User;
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
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 唯一触碰 PacketEvents 的监听器（D016）。
 * 网络线程只做：提取元数据 → 纯计算判据 → setCancelled；绝不调用 Bukkit 世界 API（铁律 3）。
 *
 * D040 修复三处致命链路问题：
 * 1. 不再依赖 `event.getPlayer()` 建立会话（PE 2.11.0 的 ProtocolPacketEvent#getPlayer
 *    泛型方法在 configuration/早期 play 阶段返回 null）→ 直接取 User#getUUID 绑定。
 * 2. 整个 onPacketReceive 包 try/catch 且**限流**打日志。PE 的 EventManager.callEvent
 *    会 catch 每个 listener 的异常并打一条带完整堆栈的 WARNING 然后跳过该 listener；
 *    未兜底时每包一条堆栈 = 1GB 日志 + 检测全程不执行。
 * 3. 全链路计数（收包/绑定/各观测型/异常），供 /mcge diag 一条命令定位断点。
 */
public final class McgePacketListener implements PacketListener {

    private static final String ATTEST_CHANNEL = "mcge:attest";
    public static final long BREAKER_HOLD_MS = 5000L;
    private static final int NBT_LIKE_MIN = 8192;
    private static final long EXC_LOG_GAP_MS = 10_000L;

    /** OP 免检用的空 sink：L1/L2/L3 与处罚链全跳过，但 L0 防火墙/熔断照常执行。 */
    private static final CheckSink EXEMPT_SINK = new CheckSink() {
        @Override public boolean onObservation(PlayerSession s, Observation o) { return false; }
        @Override public void onObservationMain(PlayerSession s, Observation o) { }
    };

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
        public final AtomicLong boundSessions = new AtomicLong();
        public final AtomicLong nullPlayerSkips = new AtomicLong();
        public final AtomicLong exceptions = new AtomicLong();
        public final Map<String, AtomicLong> byKind = new ConcurrentHashMap<>();
        public volatile String lastException = "none";
        private volatile long lastExcLogMs;

        public void kind(String k) {
            byKind.computeIfAbsent(k, x -> new AtomicLong()).incrementAndGet();
        }
        public boolean shouldLogException(long now) {
            if (now - lastExcLogMs < EXC_LOG_GAP_MS) return false;
            lastExcLogMs = now;
            return true;
        }
        public String kinds() {
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, AtomicLong> e : byKind.entrySet()) {
                if (sb.length() > 0) sb.append(' ');
                sb.append(e.getKey()).append('=').append(e.getValue().get());
            }
            return sb.length() == 0 ? "none" : sb.toString();
        }
    }

    public interface SessionResolver {
        /** uuid 由适配层从 User#getUUID 提取；不传 Bukkit Player，避免网络线程碰 Bukkit。 */
        PlayerSession resolve(Object user, UUID uuid);
    }

    private final McgeConfig cfg;
    private final FirewallPipeline firewall;
    private final AttestationService attestation;
    private final AttestationDispatch dispatch;
    private final SessionResolver resolver;
    private final CheckSink sink;
    private final Stats stats = new Stats();
    private final Map<Object, PlayerSession> sessions = new ConcurrentHashMap<>();
    private final java.util.function.Consumer<String> exceptionLog;

    public McgePacketListener(McgeConfig cfg, FirewallPipeline firewall,
                              AttestationService attestation, AttestationDispatch dispatch,
                              SessionResolver resolver, CheckSink sink,
                              java.util.function.Consumer<String> exceptionLog) {
        this.cfg = cfg; this.firewall = firewall; this.attestation = attestation;
        this.dispatch = dispatch; this.resolver = resolver; this.sink = sink;
        this.exceptionLog = exceptionLog;
    }

    public Stats stats() { return stats; }

    /** PE 2.11.0 已核验默认方法；断连时回收会话，避免 User 对象常驻内存。 */
    @Override
    public void onUserDisconnect(com.github.retrooper.packetevents.event.UserDisconnectEvent event) {
        sessions.remove(event.getUser());
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        stats.packets.incrementAndGet();
        try {
            handle(event);
        } catch (Throwable t) {
            // 必须自己吞掉：让 PE 的 EventManager 打 WARNING+堆栈就是 1GB 日志的来源
            stats.exceptions.incrementAndGet();
            String desc = t.getClass().getName() + ": " + String.valueOf(t.getMessage());
            stats.lastException = desc;
            if (stats.shouldLogException(System.currentTimeMillis())) {
                exceptionLog.accept("[MCGE] 监听器异常(已限流 10s/条, 计数=" + stats.exceptions.get()
                        + ") " + desc);
            }
        }
    }

    private void handle(PacketReceiveEvent event) {
        Object user = event.getUser();
        PlayerSession s = sessions.get(user);

        if (s == null) {
            UUID uuid = userUuid(user);
            if (uuid == null || resolver == null) { stats.nullPlayerSkips.incrementAndGet(); return; }
            s = resolver.resolve(user, uuid);
            if (s == null) return;                 // session 不可用
            sessions.put(user, s);
            stats.boundSessions.incrementAndGet();
            s.pauseUntil(System.currentTimeMillis() + cfg.detect().graceMs());
            if (s.isExempt()) return;              // 真 OP：跳过信誉挑战（L0 防火墙仍保留）
            stats.challenges.incrementAndGet();
            dispatch.sendChallenge(s, attestation.issue(s, AttestationProtocol.PHASE_PLAY_RETRY));
            return;   // 首帧只做绑定与挑战
        }

        long now = System.currentTimeMillis();
        PacketTypeCommon type = event.getPacketType();
        String kind = String.valueOf(type);
        stats.kind(kind);
        boolean sinkCancel = false;
        FrameMeta meta = null;
        CheckSink checkSink = s.isExempt() ? EXEMPT_SINK : sink;

        // TODO(实机核验)：configuration 阶段 PacketType.Configuration.Client.PLUGIN_MESSAGE
        // 的 WrapperConfigClientPluginMessage 构造 / getData / getChannelName 未核验，
        // 故本版仍只走 play 首帧挑战；不猜测 API 签名。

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
                return;
            }
            meta = FrameMeta.normal(now).withRawBytes(data.length).withState(4);
            if (data.length > NBT_LIKE_MIN) meta = meta.withNbt(data.length);
        }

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
            sinkCancel = checkSink.onObservation(s, o);
            meta = FrameMeta.normal(now).withX(x).withY(y).withYaw(yaw).withState(4);
        }

        else if (type == PacketType.Play.Client.INTERACT_ENTITY) {
            WrapperPlayClientInteractEntity w = new WrapperPlayClientInteractEntity(event);
            int id = w.getEntityId();
            if ("ATTACK".equals(String.valueOf(w.getAction()))) {
                stats.observations.incrementAndGet();
                // 网络层无服务端距离：targetDist=-1，只跑 KillAura CPS / 多目标切换
                sinkCancel = checkSink.onObservation(s, Observation.attack(now, -1, 0, id));
                s.combat().noteCombat(now);
            }
            meta = FrameMeta.normal(now).withEntityId(id).withState(4);
        }

        else if (type == PacketType.Play.Client.ANIMATION) {
            // D050：持矛时挥手=Jab 动画，开突进豁免窗口（Lunge 冲量紧随其后）
            if (s.isSpearHeld()) s.noteSpearAction(now);
            stats.observations.incrementAndGet();
            sinkCancel = checkSink.onObservation(s, Observation.simple(Observation.Kind.SWING, now, 0, null));
            meta = FrameMeta.normal(now).withState(4);
        }

        else if (type == PacketType.Play.Client.PLAYER_DIGGING) {
            WrapperPlayClientPlayerDigging w = new WrapperPlayClientPlayerDigging(event);
            if (!s.checkState().digOrder.accept(w.getSequence())) {
                stats.orderCancelled.incrementAndGet();
                // D046：包序异常只计数不丢包，避免登录插件/重连期间误丢正常破坏包
            }
            String a = String.valueOf(w.getAction());
            Observation.Kind k = a.contains("START") ? Observation.Kind.DIG_START
                    : a.contains("FINISH") ? Observation.Kind.DIG_FINISH
                    : a.contains("CANCEL") ? Observation.Kind.DIG_CANCEL : null;
            if (k != null) {
                stats.observations.incrementAndGet();
                sinkCancel = checkSink.onObservation(s, Observation.simple(k, now, w.getSequence(), a));
            }
            meta = FrameMeta.normal(now).withState(4);
        }

        else if (type == PacketType.Play.Client.PLAYER_BLOCK_PLACEMENT) {
            WrapperPlayClientPlayerBlockPlacement w = new WrapperPlayClientPlayerBlockPlacement(event);
            if (!s.checkState().placeOrder.accept(w.getSequence())) {
                stats.orderCancelled.incrementAndGet();
                // D046：同上，只计数不丢包
            }
            stats.observations.incrementAndGet();
            sinkCancel = checkSink.onObservation(s, Observation.simple(Observation.Kind.PLACE, now, w.getSequence(), null));
            meta = FrameMeta.normal(now).withState(4);
        }

        else if (type == PacketType.Play.Client.PLAYER_ABILITIES) {
            WrapperPlayClientPlayerAbilities w = new WrapperPlayClientPlayerAbilities(event);
            sinkCancel = checkSink.onObservation(s,
                    Observation.simple(Observation.Kind.ABILITIES, now, w.isFlying() ? 1 : 0, null));
            meta = FrameMeta.normal(now).withState(4);
        }
        else if (type == PacketType.Play.Client.ENTITY_ACTION) {
            sinkCancel = checkSink.onObservation(s, Observation.simple(Observation.Kind.ENTITY_ACTION, now, 0, null));
            meta = FrameMeta.normal(now).withState(4);
        }
        else if (type == PacketType.Play.Client.CLICK_WINDOW) {
            sinkCancel = checkSink.onObservation(s, Observation.simple(Observation.Kind.WINDOW_CLICK, now, 0, null));
            meta = FrameMeta.normal(now).withState(4);
        }
        else if (type == PacketType.Play.Client.PLAYER_INPUT) {
            // D050：1.21.11 PLAYER_INPUT 携带输入状态，持矛时的突进/蓄力会伴随它
            if (s.isSpearHeld()) s.noteSpearAction(now);
            meta = FrameMeta.normal(now).withState(4);
        }

        else if (type == PacketType.Play.Client.CLIENT_TICK_END) {
            // 1.21.11 客户端每 tick 的心跳；不读内容，只喂 Timer 独立窗口（D042）
            stats.observations.incrementAndGet();
            sinkCancel = checkSink.onObservation(s, Observation.simple(Observation.Kind.TICK_END, now, 0, null));
            meta = FrameMeta.normal(now).withState(4);
        }

        if (meta == null) meta = FrameMeta.normal(now).withState(4);

        if (s.breaker().isActive(now, BREAKER_HOLD_MS)) {
            stats.breakerHold.incrementAndGet();
            event.setCancelled(true);
            return;
        }

        FirewallPipeline.FirewallResult r = firewall.evaluate(s, meta);
        if (r.cancelPacket || sinkCancel) {
            stats.cancelled.incrementAndGet();
            event.setCancelled(true);
        }
        if (r.verdict == Verdict.BREAKER) {
            stats.breakers.incrementAndGet();
            if (!s.isExempt()) dispatch.onBreaker(s, r.checkId);
        }
    }

    /** 从 PE User 取 UUID；任何实现差异都不抛异常，只返回 null 交给上层计数。 */
    private UUID userUuid(Object user) {
        if (!(user instanceof User)) return null;
        try { return ((User) user).getUUID(); }
        catch (Throwable t) { return null; }
    }

    public void detach(Object user) { sessions.remove(user); }
    public Map<Object, PlayerSession> sessions() { return sessions; }
    public static String attestChannel() { return ATTEST_CHANNEL; }
    public String secretFingerprint() {
        return Integer.toHexString(cfg.attest().secret().getBytes(StandardCharsets.UTF_8).length);
    }
}
