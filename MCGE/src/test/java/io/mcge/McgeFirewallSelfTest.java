package io.mcge;

import io.mcge.config.McgeConfig;
import io.mcge.core.PlayerSession;
import io.mcge.core.Verdict;
import io.mcge.firewall.*;
import io.mcge.reputation.*;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/** B3 验收入口：L0 三条判据的零依赖自测。由 McgeSelfTest 末尾调用。 */
public final class McgeFirewallSelfTest {

    private static final long T0 = 1_700_000_000_000L;
    private static int pass = 0, fail = 0;

    /** 返回 {pass, fail}，供 B2 自测汇总。 */
    public static int[] runAll() {
        pass = 0; fail = 0;

        // ---- 畸形包：格式不变量 ----
        test("NaN 坐标 CANCEL", () -> v(meta().withX(Double.NaN)) == Verdict.CANCEL);
        test("Inf 坐标 CANCEL", () -> v(meta().withY(Double.POSITIVE_INFINITY)) == Verdict.CANCEL);
        test("NaN yaw CANCEL", () -> v(meta().withYaw(Float.NaN)) == Verdict.CANCEL);
        test("溢出坐标 CANCEL", () -> v(meta().withX(30_000_001.0)) == Verdict.CANCEL);
        test("边界坐标 PASS", () -> v(meta().withX(29_999_999.0)) == Verdict.PASS);
        test("负 entityId CANCEL", () -> v(meta().withEntityId(-1)) == Verdict.CANCEL);
        test("越界 face CANCEL", () -> v(meta().withFace(6)) == Verdict.CANCEL);
        test("越界 state CANCEL", () -> v(meta().withState(9)) == Verdict.CANCEL);
        test("cursor 越界 CANCEL", () -> v(meta().withCursor(1.5f, 0, 0)) == Verdict.CANCEL);
        test("cursor 合法 PASS", () -> v(meta().withCursor(0.5f, 0.5f, 0.5f)) == Verdict.PASS);
        test("负 rawBytes CANCEL", () -> v(meta().withRawBytes(-1)) == Verdict.CANCEL);
        test("超大单包 BREAKER", () -> v(meta().withRawBytes(2_097_153)) == Verdict.BREAKER);
        test("NBT 深度超限 BREAKER", () -> v(meta().withNbtDepth(65)) == Verdict.BREAKER);
        test("字符串超长 BREAKER", () -> v(meta().withMaxStringLen(32_768)) == Verdict.BREAKER);

        // ---- PPS 熔断 ----
        test("正常 PPS PASS", () -> { Fixture f = fx(); for (int i = 0; i < 100; i++) f.p.evaluate(f.s, meta()); return !f.s.breaker().isTripped() && f.s.tier() == ReputationTier.STANDARD; });
        test("1 秒 1501 包触发 BREAKER", () -> { Fixture f = fx(); Verdict last = Verdict.PASS; for (int i = 0; i <= 1500; i++) last = f.p.evaluate(f.s, meta()).verdict; return last == Verdict.BREAKER; });
        test("熔断 trip BreakerState", () -> { Fixture f = fx(); floodPps(f); return f.s.breaker().isTripped() && f.s.breaker().sinceMs() == T0; });
        test("熔断撤销 VERIFIED 降采样", () -> { Fixture f = fx(); grantVerified(f); floodPps(f); return f.s.tier() == ReputationTier.ESCALATED && f.s.frameCapacity() == 120; });
        test("熔断不进判决链", () -> { Fixture f = fx(); floodPps(f); return f.s.vl().hardInWindow(T0) == 0; });
        test("PPS 滑窗 1 秒过期", () -> { Fixture f = fx(); for (int i = 0; i < 1500; i++) f.p.evaluate(f.s, meta()); int before = f.s.ppsBudget().countWithin(T0, 1000); int after = f.s.ppsBudget().countWithin(T0 + 1001, 1000); return before == 1500 && after == 0; });

        // ---- NBT 累计预算（合法撞车点不误杀） ----
        test("单次大 NBT 不误杀", () -> { Fixture f = fx(); return f.p.evaluate(f.s, meta().withNbt(1_000_000)).verdict == Verdict.PASS; });
        test("1 秒累计超预算 BREAKER", () -> { Fixture f = fx(); Verdict r = Verdict.PASS; for (int i = 0; i < 9; i++) r = f.p.evaluate(f.s, meta().withNbt(1_000_000)).verdict; return r == Verdict.BREAKER; });
        test("NBT 累计滑窗 1 秒", () -> { Fixture f = fx(); f.s.nbtBudget().add(T0, 1_000_000); long a = f.s.nbtBudget().sumWithin(T0, 1000); long b = f.s.nbtBudget().sumWithin(T0 + 1001, 1000); return a == 1_000_000 && b == 0; });
        test("NBT 超限触发 ESCALATED", () -> { Fixture f = fx(); for (int i = 0; i < 9; i++) f.p.evaluate(f.s, meta().withNbt(1_000_000)); return f.s.tier() == ReputationTier.ESCALATED; });
        test("无 NBT 包不累计", () -> { Fixture f = fx(); f.p.evaluate(f.s, meta()); return f.s.nbtBudget().size() == 0; });

        // ---- 管线语义 ----
        test("CANCEL 丢包且不进处罚链", () -> { Fixture f = fx(); FirewallPipeline.FirewallResult r = f.p.evaluate(f.s, meta().withX(Double.NaN)); return r.verdict == Verdict.CANCEL && r.cancelPacket && f.s.vl().hardInWindow(T0) == 0 && f.s.tier() == ReputationTier.STANDARD; });
        test("PASS 不取消包", () -> { Fixture f = fx(); FirewallPipeline.FirewallResult r = f.p.evaluate(f.s, meta()); return r.verdict == Verdict.PASS && !r.cancelPacket && r.checkId == null; });
        test("检查顺序固定 3 条", () -> { Fixture f = fx(); return f.p.checks().size() == 3 && f.p.checks().get(0).id().equals("MalformedPacket") && f.p.checks().get(1).id().equals("PpsFlood") && f.p.checks().get(2).id().equals("NbtFlood"); });
        test("L0 不返回 SOFT/HARD", () -> { Fixture f = fx(); for (FirewallCheck c : f.p.checks()) { Verdict x = c.check(f.cfg, f.s, meta()); if (x == Verdict.SOFT || x == Verdict.HARD) return false; } return true; });
        test("config 防火墙阈值对齐", () -> { McgeConfig c = McgeConfig.defaults(); return c.firewall().maxRawBytes() == 2_097_152 && c.firewall().maxNbtDepth() == 64 && c.firewall().maxStringLen() == 32_767 && c.firewall().ppsBreaker() == 1500 && c.firewall().nbtBytesPerSecond() == 8_388_608L; });

        // ---- AttestationCodec 线格式（B5 客户端 mod 的对照实现） ----
        test("challenge 往返", () -> { Fixture f = fx(); AttestationChallenge c = f.att.issue(f.s, AttestationProtocol.PHASE_CONFIG); AttestationChallenge d = AttestationCodec.decodeChallenge(AttestationCodec.encodeChallenge(c)); return d.version == c.version && d.phase == c.phase && java.util.Arrays.equals(d.nonce(), c.nonce()) && d.issuedAtMs == c.issuedAtMs && d.protocolVersion == c.protocolVersion && d.sessionId.equals(c.sessionId); });
        test("response 往返", () -> { Fixture f = fx(); AttestationChallenge c = f.att.issue(f.s, AttestationProtocol.PHASE_CONFIG); byte[] secret = f.cfg.attest().secret().getBytes(StandardCharsets.UTF_8); AttestationResponse shell = new AttestationResponse((byte) 1, c.nonce(), f.s.uuid().toString(), 774, f.s.sessionId(), T0, "1.0.0", new byte[16]); AttestationResponse r = new AttestationResponse((byte) 1, c.nonce(), shell.uuid, 774, shell.sessionId, T0, "1.0.0", MacUtil.compute(secret, c, shell)); AttestationResponse d = AttestationCodec.decodeResponse(AttestationCodec.encodeResponse(r)); return java.util.Arrays.equals(d.mac(), r.mac()) && d.uuid.equals(r.uuid) && d.modVersion.equals(r.modVersion) && d.clientTimeMs == T0; });
        test("codec 解码结果可通过信誉校验", () -> { Fixture f = fx(); AttestationChallenge c = f.att.issue(f.s, AttestationProtocol.PHASE_CONFIG); byte[] secret = f.cfg.attest().secret().getBytes(StandardCharsets.UTF_8); AttestationResponse shell = new AttestationResponse((byte) 1, c.nonce(), f.s.uuid().toString(), 774, f.s.sessionId(), T0, "1.0.0", new byte[16]); AttestationResponse wire = AttestationCodec.decodeResponse(AttestationCodec.encodeResponse(new AttestationResponse((byte) 1, c.nonce(), shell.uuid, 774, shell.sessionId, T0, "1.0.0", MacUtil.compute(secret, c, shell)))); return f.att.onResponse(f.s, wire) && f.s.tier() == ReputationTier.VERIFIED; });
        test("截断包抛 CodecException", () -> { try { AttestationCodec.decodeResponse(new byte[]{1, 2, 3}); return false; } catch (AttestationCodec.CodecException e) { return true; } });
        test("超长 String 抛 CodecException", () -> { byte[] bad = new byte[]{1, 0, 0, 0, 99, 99, 99, 99}; try { AttestationCodec.decodeResponse(bad); return false; } catch (AttestationCodec.CodecException e) { return true; } });
        test("尾随字节被拒", () -> { Fixture f = fx(); AttestationChallenge c = f.att.issue(f.s, AttestationProtocol.PHASE_CONFIG); byte[] ok = AttestationCodec.encodeChallenge(c); byte[] extra = java.util.Arrays.copyOf(ok, ok.length + 1); try { AttestationCodec.decodeChallenge(extra); return false; } catch (AttestationCodec.CodecException e) { return true; } });
        test("超大包被拒", () -> { try { AttestationCodec.decodeResponse(new byte[4097]); return false; } catch (AttestationCodec.CodecException e) { return true; } });

        System.out.println("== B3 firewallSelfTest: " + pass + " passed, " + fail + " failed ==");
        return new int[]{pass, fail};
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

    private static final class Fixture {
        final McgeConfig cfg = McgeConfig.defaults();
        final AtomicLong clock = new AtomicLong(T0);
        final InMemoryNonceStore store = new InMemoryNonceStore();
        final DefaultAttestationService att = new DefaultAttestationService(cfg, store, clock::get);
        final PlayerSession s = new PlayerSession(cfg, UUID.randomUUID(), "sess-1");
        final FirewallPipeline p = new FirewallPipeline(cfg);
        Fixture() { p.setAttestation(att); }
    }

    private static Fixture fx() { return new Fixture(); }
    private static FrameMeta meta() { return FrameMeta.normal(T0); }
    private static Verdict v(FrameMeta m) { Fixture f = fx(); return f.p.evaluate(f.s, m).verdict; }

    private static void floodPps(Fixture f) {
        for (int i = 0; i <= 1500; i++) f.p.evaluate(f.s, meta());
    }

    /** 用真实 MAC 通过信誉挑战，拿到 VERIFIED。 */
    private static void grantVerified(Fixture f) {
        AttestationChallenge c = f.att.issue(f.s, AttestationProtocol.PHASE_CONFIG);
        byte[] secret = f.cfg.attest().secret().getBytes(StandardCharsets.UTF_8);
        AttestationResponse shell = new AttestationResponse((byte) 1, c.nonce(),
                f.s.uuid().toString(), 774, f.s.sessionId(), T0, "1.0.0", new byte[16]);
        byte[] mac = MacUtil.compute(secret, c, shell);
        f.att.onResponse(f.s, new AttestationResponse((byte) 1, c.nonce(),
                f.s.uuid().toString(), 774, f.s.sessionId(), T0, "1.0.0", mac));
    }
}
