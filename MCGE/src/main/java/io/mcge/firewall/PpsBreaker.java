package io.mcge.firewall;

import io.mcge.config.McgeConfig;
import io.mcge.core.PlayerSession;
import io.mcge.core.Verdict;

/**
 * 包时序与频率：1 秒滑窗 PPS 超阈值直接熔断。
 *
 * 注意判据修正（GLOSSARY）：**包间隔方差极小是 vanilla 特征，不单独判挂**。
 * 本类只管绝对速率（1 秒数千包量级），方差/Timer 归 L1 事务时钟，不在这里。
 */
public final class PpsBreaker implements FirewallCheck {
    private static final long WINDOW_MS = 1000L;

    @Override
    public String id() { return "PpsFlood"; }

    @Override
    public Verdict check(McgeConfig cfg, PlayerSession s, FrameMeta m) {
        PpsBudget b = s.ppsBudget();
        b.add(m.nowMs);
        int count = b.countWithin(m.nowMs, WINDOW_MS);
        if (count > cfg.firewall().ppsBreaker()) return Verdict.BREAKER;
        return Verdict.PASS;
    }

    /** 与 MCGE_API_DRAFT.md 的 PpsBreaker 接口兼容的便捷入口。 */
    public boolean accept(PlayerSession s, long nowMs) {
        PpsBudget b = s.ppsBudget();
        b.add(nowMs);
        return b.countWithin(nowMs, WINDOW_MS) <= s.cfg().firewall().ppsBreaker();
    }

    public Verdict state(PlayerSession s) {
        return s.breaker().isTripped() ? Verdict.BREAKER : Verdict.PASS;
    }
}
