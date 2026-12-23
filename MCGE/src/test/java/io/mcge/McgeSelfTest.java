package io.mcge;

import io.mcge.config.McgeConfig;
import io.mcge.core.CombatWindow;
import io.mcge.core.Frame;
import io.mcge.core.PlayerSession;
import io.mcge.core.ViolationView;
import io.mcge.reputation.*;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * B2 验收入口：零依赖自测（无 JUnit / 无 Bukkit / 无 PacketEvents）。
 * 沙盒：java -cp out io.mcge.McgeSelfTest
 * 本地：./gradlew selfTest （或 gradle check）
 */
public final class McgeSelfTest {

    private static final long T0 = 1_700_000_000_000L;
    private static final byte[] SECRET = McgeConfig.defaults().attest().secret().getBytes(StandardCharsets.UTF_8);

    private static AtomicLong clock;
    private static McgeConfig cfg;
    private static InMemoryNonceStore store;
    private static DefaultAttestationService svc;
    private static int pass = 0, fail = 0;

    public static void main(String[] args) {
        // ---- 协议校验清单 8 条 ----
        test("CHECK1 version", () -> { fresh(); Fixture f = issue(); AttestationResponse r = sign(f.c, raw(f, 2, null, null, null, null, null)); return !svc.onResponse(f.s, r) && svc.stateOf(f.s) == AttestationState.STANDARD; });
        test("CHECK2 unknown nonce", () -> { fresh(); Fixture f = issue(); AttestationResponse r = sign(f.c, raw(f, null, new byte[16], null, null, null, null)); return !svc.onResponse(f.s, r) && svc.stateOf(f.s) == AttestationState.STANDARD; });
        test("CHECK2 replay rejected", () -> { fresh(); Fixture f = issue(); AttestationResponse r = valid(f); boolean a = svc.onResponse(f.s, r); boolean b = svc.onResponse(f.s, r); return a && !b && svc.stateOf(f.s) == AttestationState.VERIFIED; });
        test("CHECK3 ttl", () -> { fresh(); Fixture f = issue(); AttestationResponse r = valid(f); clock.addAndGet(5001); return !svc.onResponse(f.s, r) && svc.stateOf(f.s) == AttestationState.STANDARD; });
        test("CHECK4 sessionId", () -> { fresh(); Fixture f = issue(); AttestationResponse r = sign(f.c, raw(f, null, null, null, "other-session", null, null)); return !svc.onResponse(f.s, r) && svc.stateOf(f.s) == AttestationState.STANDARD; });
        test("CHECK5 uuid", () -> { fresh(); Fixture f = issue(); AttestationResponse r = sign(f.c, withUuid(f, UUID.randomUUID().toString())); return !svc.onResponse(f.s, r) && svc.stateOf(f.s) == AttestationState.STANDARD; });
        test("CHECK6 protocolVersion", () -> { fresh(); Fixture f = issue(); AttestationResponse r = sign(f.c, raw(f, null, null, 773, null, null, null)); return !svc.onResponse(f.s, r) && svc.stateOf(f.s) == AttestationState.STANDARD; });
        test("CHECK7 mac", () -> { fresh(); Fixture f = issue(); AttestationResponse r = valid(f); byte[] bad = r.mac().clone(); bad[0] ^= 0x01; AttestationResponse b = new AttestationResponse(r.version, r.nonce(), r.uuid, r.protocolVersion, r.sessionId, r.clientTimeMs, r.modVersion, bad); return !svc.onResponse(f.s, b) && svc.stateOf(f.s) == AttestationState.STANDARD; });
        test("CHECK8 modVersion", () -> { fresh(); Fixture f = issue(); AttestationResponse r = sign(f.c, raw(f, null, null, null, null, null, "9.9.9")); return !svc.onResponse(f.s, r) && svc.stateOf(f.s) == AttestationState.STANDARD; });

        // ---- 正常路径 ----
        test("valid response -> VERIFIED", () -> { fresh(); Fixture f = issue(); boolean ok = svc.onResponse(f.s, valid(f)); return ok && svc.stateOf(f.s) == AttestationState.VERIFIED && f.s.tier() == ReputationTier.VERIFIED; });
        test("VERIFIED only reduces cost, never exempts", () -> { fresh(); Fixture f = issue(); svc.onResponse(f.s, valid(f)); return cfg.verified().transactionMs() > 0 && cfg.verified().expensiveSample() > 0 && cfg.verified().frames() > 0; });
        test("tier profiles match spec", () -> cfg.verified().transactionMs() == 3000 && cfg.verified().expensiveSample() == 5 && cfg.verified().frames() == 20
                && cfg.standard().transactionMs() == 1500 && cfg.standard().expensiveSample() == 1 && cfg.standard().frames() == 40
                && cfg.escalated().transactionMs() == 750 && cfg.escalated().expensiveSample() == 1 && cfg.escalated().frames() == 120
                && cfg.escalated().minHoldMs() == 60000 && cfg.escalated().silenceMs() == 30000);
        test("frame capacity follows tier", () -> { fresh(); Fixture f = issue(); f.s.tier(ReputationTier.VERIFIED); int a = f.s.frameCapacity(); f.s.tier(ReputationTier.ESCALATED); int b = f.s.frameCapacity(); f.s.tier(ReputationTier.STANDARD); return a == 20 && b == 120 && f.s.frameCapacity() == 40; });
        test("frame deque trims to capacity", () -> { fresh(); Fixture f = issue(); for (int i = 0; i < 100; i++) f.s.offer(new Frame(i, true, false, 0, 0, 0, 0, 0, true, 0)); return f.s.frames().size() == 40; });

        // ---- 补发 / 超时 ----
        test("retry reuses nonce and issuedAtMs", () -> { fresh(); Fixture f = issue(); svc.onTimeout(f.s); AttestationChallenge retry = svc.issue(f.s, AttestationProtocol.PHASE_PLAY_RETRY); return retry.phase == 1 && Arrays.equals(retry.nonce(), f.c.nonce()) && retry.issuedAtMs == f.c.issuedAtMs; });
        test("retry response can still grant VERIFIED", () -> { fresh(); Fixture f = issue(); clock.addAndGet(3000); svc.onTimeout(f.s); AttestationChallenge retry = svc.issue(f.s, AttestationProtocol.PHASE_PLAY_RETRY); Fixture g = new Fixture(f.s, retry); return svc.onResponse(g.s, valid(g)); });
        test("timeout -> STANDARD, never refuses login", () -> { fresh(); Fixture f = issue(); svc.onTimeout(f.s); return svc.stateOf(f.s) == AttestationState.STANDARD && f.s.tier() == ReputationTier.STANDARD; });
        test("no-mod client (timeout path) is STANDARD", () -> { fresh(); Fixture f = issue(); svc.onTimeout(f.s); return cfg.profile(f.s.tier()).transactionMs() == 1500; });

        // ---- ESCALATED 撤销规则 ----
        test("every cause escalates", () -> { for (EscalationCause c : EscalationCause.values()) { fresh(); Fixture f = issue(); svc.onResponse(f.s, valid(f)); svc.escalate(f.s, c); if (f.s.tier() != ReputationTier.ESCALATED || f.s.frameCapacity() != 120 || svc.stateOf(f.s) != AttestationState.ESCALATED) return false; } return true; });
        test("escalation revokes VERIFIED downsampling", () -> { fresh(); Fixture f = issue(); svc.onResponse(f.s, valid(f)); svc.escalate(f.s, EscalationCause.REPORT); return cfg.profile(f.s.tier()).transactionMs() == 750 && cfg.profile(f.s.tier()).frames() == 120; });
        test("escalation listener fires", () -> { fresh(); Fixture f = issue(); final UUID[] seen = new UUID[1]; final EscalationCause[] cause = new EscalationCause[1]; svc.setEscalationListener((u, c) -> { seen[0] = u; cause[0] = c; }); svc.escalate(f.s, EscalationCause.BREAKER); return f.s.uuid().equals(seen[0]) && cause[0] == EscalationCause.BREAKER; });
        test("late response cannot wash ESCALATED", () -> { fresh(); Fixture f = issue(); AttestationResponse r = valid(f); svc.escalate(f.s, EscalationCause.REPORT); boolean ok = svc.onResponse(f.s, r); return !ok && f.s.tier() == ReputationTier.ESCALATED && svc.stateOf(f.s) == AttestationState.ESCALATED; });
        test("cooldown needs minHold 60s", () -> { fresh(); Fixture f = issue(); svc.escalate(f.s, EscalationCause.SOFT); clock.addAndGet(59_000); svc.tickDecay(clock.get()); return f.s.tier() == ReputationTier.ESCALATED; });
        test("cooldown needs silence 30s", () -> { fresh(); Fixture f = issue(); svc.escalate(f.s, EscalationCause.HARD); clock.addAndGet(60_000); svc.escalate(f.s, EscalationCause.SOFT); clock.addAndGet(29_000); svc.tickDecay(clock.get()); return f.s.tier() == ReputationTier.ESCALATED; });
        test("exit -> STANDARD, never back to VERIFIED", () -> { fresh(); Fixture f = issue(); svc.escalate(f.s, EscalationCause.REPORT); clock.addAndGet(90_000); svc.tickDecay(clock.get()); return f.s.tier() == ReputationTier.STANDARD && svc.stateOf(f.s) == AttestationState.STANDARD; });
        test("new alert restarts cooldown", () -> { fresh(); Fixture f = issue(); svc.escalate(f.s, EscalationCause.REPORT); clock.addAndGet(90_000); svc.escalate(f.s, EscalationCause.SOFT); svc.tickDecay(clock.get()); return f.s.tier() == ReputationTier.ESCALATED; });
        test("VERIFIED requires re-attestation next login", () -> { fresh(); Fixture f = issue(); svc.escalate(f.s, EscalationCause.REPORT); clock.addAndGet(90_000); svc.tickDecay(clock.get()); AttestationChallenge c2 = svc.issue(f.s, AttestationProtocol.PHASE_CONFIG); return svc.onResponse(f.s, valid(new Fixture(f.s, c2))) && f.s.tier() == ReputationTier.VERIFIED; });

        // ---- MAC / 编码 ----
        test("mac input order is sensitive", () -> { fresh(); Fixture f = issue(); AttestationResponse r = valid(f); byte[] base = MacUtil.buildInput(f.c, r); byte[] changed = MacUtil.buildInput(f.c, raw(f, null, null, null, null, r.clientTimeMs + 1, null)); return !Arrays.equals(base, changed) && MacUtil.compute(SECRET, f.c, r).length == 16; });
        test("constantTimeEquals", () -> MacUtil.constantTimeEquals(new byte[16], new byte[16]) && !MacUtil.constantTimeEquals(new byte[16], new byte[15]));
        test("protocol constants", () -> AttestationProtocol.VERSION == 1 && AttestationProtocol.PROTOCOL_VERSION == 774 && AttestationProtocol.NONCE_LEN == 16 && AttestationProtocol.MAC_LEN == 16);

        // ---- core 层 ----
        test("combat window 10s", () -> { CombatWindow w = new CombatWindow(); w.noteCombat(T0); return w.isOpen(T0 + 9_000) && !w.isOpen(T0 + 10_001); });
        test("violation view 10min sliding", () -> { ViolationView v = new ViolationView(); v.addHard(T0); v.addHard(T0 + 599_000); return v.hardInWindow(T0 + 600_001) == 1; });

        System.out.println("\n== B2 selfTest: " + pass + " passed, " + fail + " failed ==");

        // B3 / B4 / B5 自测一并纳入验收入口
        int[] b3 = McgeFirewallSelfTest.runAll();
        int[] b4 = McgeVerdictSelfTest.runAll();
        int[] b5 = McgeCrossCheck.runAll();
        int[] b7 = McgeCheckSelfTest.runAll();
        pass += b3[0] + b4[0] + b5[0] + b7[0];
        fail += b3[1] + b4[1] + b5[1] + b7[1];

        System.out.println("== 合计: " + pass + " passed, " + fail + " failed ==");
        if (fail > 0) throw new AssertionError(fail + " self tests failed");
    }

    // ---------- helpers ----------
    private interface Case { boolean run(); }

    private static void test(String name, Case c) {
        try {
            if (c.run()) { pass++; System.out.println("PASS " + name); }
            else { fail++; System.out.println("FAIL " + name); }
        } catch (Throwable t) {
            fail++; System.out.println("FAIL " + name + " (threw " + t + ")");
        }
    }

    private static void fresh() {
        clock = new AtomicLong(T0);
        cfg = McgeConfig.defaults();
        store = new InMemoryNonceStore();
        svc = new DefaultAttestationService(cfg, store, clock::get);
    }

    private static final class Fixture {
        final PlayerSession s;
        final AttestationChallenge c;
        Fixture(PlayerSession s, AttestationChallenge c) { this.s = s; this.c = c; }
    }

    private static Fixture issue() {
        PlayerSession s = new PlayerSession(cfg, UUID.randomUUID(), UUID.randomUUID().toString().substring(0, 8));
        return new Fixture(s, svc.issue(s, AttestationProtocol.PHASE_CONFIG));
    }

    private static AttestationResponse raw(Fixture f, Integer version, byte[] nonce, Integer proto,
                                           String sessionId, Long clientTime, String modVersion) {
        return new AttestationResponse(
                version == null ? (byte) cfg.attest().version() : version.byteValue(),
                nonce == null ? f.c.nonce() : nonce,
                f.s.uuid().toString(),
                proto == null ? cfg.attest().protocolVersion() : proto,
                sessionId == null ? f.s.sessionId() : sessionId,
                clientTime == null ? clock.get() : clientTime,
                modVersion == null ? "1.0.0" : modVersion,
                new byte[AttestationProtocol.MAC_LEN]);
    }

    private static AttestationResponse withUuid(Fixture f, String uuid) {
        AttestationResponse r = raw(f, null, null, null, null, null, null);
        return new AttestationResponse(r.version, r.nonce(), uuid, r.protocolVersion,
                r.sessionId, r.clientTimeMs, r.modVersion, r.mac());
    }

    private static AttestationResponse sign(AttestationChallenge c, AttestationResponse r) {
        byte[] mac = MacUtil.compute(SECRET, c, r);
        return new AttestationResponse(r.version, r.nonce(), r.uuid, r.protocolVersion,
                r.sessionId, r.clientTimeMs, r.modVersion, mac);
    }

    private static AttestationResponse valid(Fixture f) {
        return sign(f.c, raw(f, null, null, null, null, null, null));
    }
}
