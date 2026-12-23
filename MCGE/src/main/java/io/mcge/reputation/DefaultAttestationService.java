package io.mcge.reputation;

import io.mcge.config.McgeConfig;
import io.mcge.config.TierProfile;
import io.mcge.core.PlayerSession;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.LongSupplier;

/**
 * 信誉层状态机。与 MCGE_NONCE_PROTOCOL.md §3/§4/§8 逐条对齐。
 * 纯计算、零 Bukkit / 零 PacketEvents；时间由 LongSupplier 注入，便于单测控时。
 */
public final class DefaultAttestationService implements AttestationService {

    private final McgeConfig cfg;
    private final NonceStore store;
    private final LongSupplier nowMs;
    private final SecureRandom rng = new SecureRandom();
    private final byte[] secret;

    private final Map<UUID, PlayerSession> sessions = new ConcurrentHashMap<>();
    private final Map<UUID, AttestationState> states = new ConcurrentHashMap<>();
    private final Map<UUID, AttestationChallenge> pendingByPlayer = new ConcurrentHashMap<>();
    private final Map<UUID, EscalationRecord> escalations = new ConcurrentHashMap<>();

    /** B4 用此回调写 tier 变迁日志与 case 证据包。 */
    private BiConsumer<UUID, EscalationCause> escalationListener = (u, c) -> { };

    public DefaultAttestationService(McgeConfig cfg, NonceStore store, LongSupplier nowMs) {
        this.cfg = cfg;
        this.store = store;
        this.nowMs = nowMs;
        this.secret = cfg.attest().secret().getBytes(StandardCharsets.UTF_8);
    }

    public void setEscalationListener(BiConsumer<UUID, EscalationCause> l) {
        this.escalationListener = l;
    }

    @Override
    public AttestationChallenge issue(PlayerSession s, byte phase) {
        sessions.put(s.uuid(), s);
        long now = nowMs.getAsLong();

        // 补发复用同一 nonce / 同一 issuedAtMs：pending 不重置，TTL 仍从首次发起算。
        if (phase == AttestationProtocol.PHASE_PLAY_RETRY) {
            AttestationChallenge prev = pendingByPlayer.get(s.uuid());
            if (prev != null && store.isLive(prev.nonce())) {
                states.put(s.uuid(), AttestationState.PENDING_CHALLENGE);
                return prev.asRetry();
            }
        }

        byte[] nonce = new byte[AttestationProtocol.NONCE_LEN];
        rng.nextBytes(nonce);
        AttestationChallenge c = new AttestationChallenge(
                (byte) cfg.attest().version(), phase, nonce, now,
                cfg.attest().protocolVersion(), s.sessionId());
        store.put(c);
        pendingByPlayer.put(s.uuid(), c);
        states.put(s.uuid(), AttestationState.PENDING_CHALLENGE);
        return c;
    }

    @Override
    public boolean onResponse(PlayerSession s, AttestationResponse r) {
        UUID id = s.uuid();
        AttestationState st = states.getOrDefault(id, AttestationState.NEW);
        long now = nowMs.getAsLong();

        // 迟到应答防洗白：ESCALATED 期间任何应答都不改变 tier，仅作一次性消费。
        if (st == AttestationState.ESCALATED) {
            store.consume(r.nonce(), s.sessionId());
            return false;
        }

        // CHECK 1: version
        if (r.version != (byte) cfg.attest().version()) return reject(s, "version");

        // CHECK 2: nonce 在 pending 表、状态 PENDING、未被消费（原子）
        Pending p = store.consume(r.nonce(), s.sessionId());
        if (p == null) return reject(s, "nonce");
        AttestationChallenge c = p.challenge;
        pendingByPlayer.remove(id, c);

        // CHECK 3: issuedAtMs 起 TTL ≤ 总上限，且时钟未回拨
        long age = now - c.issuedAtMs;
        if (age < 0 || age > cfg.attest().timeoutTotalMs()) return reject(s, "ttl");

        // CHECK 4: sessionId 与本次登录会话一致
        if (!c.sessionId.equals(r.sessionId) || !c.sessionId.equals(s.sessionId()))
            return reject(s, "sessionId");

        // CHECK 5: uuid 与登录会话 UUID 一致
        if (!s.uuid().toString().equalsIgnoreCase(r.uuid)) return reject(s, "uuid");

        // CHECK 6: protocolVersion == 774
        if (r.protocolVersion != cfg.attest().protocolVersion()) return reject(s, "protocolVersion");

        // CHECK 7: MAC 相等（常量时间）
        if (!MacUtil.constantTimeEquals(r.mac(), MacUtil.compute(secret, c, r)))
            return reject(s, "mac");

        // CHECK 8: modVersion 在允许集合内
        if (!cfg.attest().allowedModVersions().contains(r.modVersion))
            return reject(s, "modVersion");

        // 全过 → VERIFIED：只降检测开销，不免检 / 免回拉 / 免封（D008 红线）
        if (st == AttestationState.PENDING_CHALLENGE || st == AttestationState.NEW
                || st == AttestationState.STANDARD) {
            states.put(id, AttestationState.VERIFIED);
            s.tier(ReputationTier.VERIFIED);
            return true;
        }
        return false;
    }

    /** 任一校验失败：标记 consumed 已由 store 完成，转 STANDARD，不踢不封不刷屏。 */
    private boolean reject(PlayerSession s, String why) {
        AttestationState st = states.getOrDefault(s.uuid(), AttestationState.NEW);
        if (st == AttestationState.PENDING_CHALLENGE || st == AttestationState.NEW) {
            states.put(s.uuid(), AttestationState.STANDARD);
            s.tier(ReputationTier.STANDARD);
        }
        return false;
    }

    @Override
    public void onTimeout(PlayerSession s) {
        // 不清理 pending：play 首帧可能补发复用同 nonce。过期 pending 由 tickDecay 顺带 sweep。
        AttestationState st = states.getOrDefault(s.uuid(), AttestationState.NEW);
        if (st == AttestationState.PENDING_CHALLENGE) {
            states.put(s.uuid(), AttestationState.STANDARD);
            s.tier(ReputationTier.STANDARD);
        }
    }

    @Override
    public void escalate(PlayerSession s, EscalationCause cause) {
        long now = nowMs.getAsLong();
        UUID id = s.uuid();
        sessions.put(id, s);
        EscalationRecord rec = escalations.computeIfAbsent(id, u -> new EscalationRecord(now, cause));
        AttestationState st = states.getOrDefault(id, AttestationState.NEW);
        if (st != AttestationState.ESCALATED) {
            rec.escalatedAtMs = now;
            rec.lastAlertMs = now;
            rec.cause = cause;
        } else {
            rec.lastAlertMs = now;      // 新告警重新计时（D015）
            rec.cause = cause;
        }
        states.put(id, AttestationState.ESCALATED);
        s.tier(ReputationTier.ESCALATED);   // 撤销全部 VERIFIED 降采样，帧历史自动拉到 120
        escalationListener.accept(id, cause);
    }

    @Override
    public void tickDecay(long nowMsParam) {
        TierProfile e = cfg.escalated();
        for (Map.Entry<UUID, EscalationRecord> en : escalations.entrySet()) {
            UUID id = en.getKey();
            AttestationState st = states.getOrDefault(id, AttestationState.NEW);
            EscalationRecord rec = en.getValue();
            if (st == AttestationState.ESCALATED
                    && nowMsParam - rec.escalatedAtMs >= e.minHoldMs()
                    && nowMsParam - rec.lastAlertMs >= e.silenceMs()) {
                states.put(id, AttestationState.STANDARD);   // 不回 VERIFIED
                PlayerSession s = sessions.get(id);
                if (s != null) s.tier(ReputationTier.STANDARD);
                escalations.remove(id);
            }
        }
        // 清理过期 pending，防内存泄漏（不阻塞登录，与信誉状态无关）
        for (Map.Entry<UUID, AttestationChallenge> en : pendingByPlayer.entrySet()) {
            AttestationChallenge c = en.getValue();
            if (nowMsParam - c.issuedAtMs > cfg.attest().timeoutTotalMs()) {
                pendingByPlayer.remove(en.getKey(), c);
            }
        }
    }

    @Override
    public ReputationTier tierOf(PlayerSession s) { return s.tier(); }

    @Override
    public AttestationState stateOf(PlayerSession s) {
        return states.getOrDefault(s.uuid(), AttestationState.NEW);
    }

    private static final class EscalationRecord {
        long escalatedAtMs;
        long lastAlertMs;
        EscalationCause cause;

        EscalationRecord(long now, EscalationCause cause) {
            this.escalatedAtMs = now;
            this.lastAlertMs = now;
            this.cause = cause;
        }
    }
}
