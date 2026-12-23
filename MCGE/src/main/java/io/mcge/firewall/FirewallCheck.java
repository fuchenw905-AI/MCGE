package io.mcge.firewall;

import io.mcge.config.McgeConfig;
import io.mcge.core.PlayerSession;
import io.mcge.core.Verdict;

/**
 * L0 前置校验统一接口（签名与 MCGE_API_DRAFT.md 一致）。
 * 只允许返回 PASS / CANCEL / BREAKER；绝不返回 SOFT / HARD，
 * 因为 L0 不进处罚链（D010）。
 */
public interface FirewallCheck {
    String id();
    Verdict check(McgeConfig cfg, PlayerSession s, FrameMeta m);
}
