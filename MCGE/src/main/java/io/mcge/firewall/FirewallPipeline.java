package io.mcge.firewall;

import io.mcge.config.McgeConfig;
import io.mcge.core.PlayerSession;
import io.mcge.core.Verdict;
import io.mcge.reputation.AttestationService;
import io.mcge.reputation.EscalationCause;

import java.util.ArrayList;
import java.util.List;

/**
 * L0 前置串行管线。顺序固定：先最便宜的格式不变量，再累计预算。
 * - 任一 BREAKER：立即熔断 → trip BreakerState → escalate(BREAKER)，**不进判决链**
 * - 任一 CANCEL：丢包，不进处罚链，不触发 kick/封
 * - 全 PASS：放行到 L1
 *
 * 熔断是唯一允许「立即压制」的动作，但仍不直封（铁律 5：除熔断外禁止单点直封）。
 */
public final class FirewallPipeline {

    private final McgeConfig cfg;
    private final List<FirewallCheck> checks = new ArrayList<>();
    private final MalformedPacketCheck malformed = new MalformedPacketCheck();
    private final PpsBreaker pps = new PpsBreaker();
    private final NbtSanity nbt = new NbtSanity();
    private AttestationService attestation;

    public FirewallPipeline(McgeConfig cfg) {
        this.cfg = cfg;
        checks.add(malformed);
        checks.add(pps);
        checks.add(nbt);
    }

    /** B4 装配时注入；为 null 时熔断只做本地压制，不加档。 */
    public void setAttestation(AttestationService a) { this.attestation = a; }

    public List<FirewallCheck> checks() { return checks; }

    public FirewallResult evaluate(PlayerSession s, FrameMeta m) {
        String cancelBy = null;
        for (FirewallCheck c : checks) {
            Verdict v = c.check(cfg, s, m);
            if (v == Verdict.BREAKER) {
                s.breaker().trip(m.nowMs);
                if (attestation != null && !s.isExempt()) attestation.escalate(s, EscalationCause.BREAKER);
                return new FirewallResult(Verdict.BREAKER, c.id(), true);
            }
            if (v == Verdict.CANCEL) {
                // 格式不变量失败立即丢包；后续预算检查不再累计这个坏包
                return new FirewallResult(Verdict.CANCEL, c.id(), true);
            }
            if (v != Verdict.PASS) {
                // 防御：L0 层不应出现 SOFT/HARD，出现即视为配置/实装错误，按 CANCEL 处理
                cancelBy = c.id();
                return new FirewallResult(Verdict.CANCEL, cancelBy, true);
            }
        }
        return new FirewallResult(Verdict.PASS, null, false);
    }

    public static final class FirewallResult {
        public final Verdict verdict;
        public final String checkId;
        public final boolean cancelPacket;

        public FirewallResult(Verdict verdict, String checkId, boolean cancelPacket) {
            this.verdict = verdict;
            this.checkId = checkId;
            this.cancelPacket = cancelPacket;
        }
    }
}
