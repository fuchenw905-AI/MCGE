package io.mcge.reputation;

import io.mcge.core.PlayerSession;

/** 信誉层对外唯一入口；签名与 MCGE_API_DRAFT.md 一致。 */
public interface AttestationService {
    AttestationChallenge issue(PlayerSession s, byte phase);
    /** 8 条校验全过才 true；任一失败 → STANDARD，不踢不封不告警刷屏。 */
    boolean onResponse(PlayerSession s, AttestationResponse r);
    /** 超时即转 STANDARD，放行进服；绝不阻塞登录。 */
    void onTimeout(PlayerSession s);
    void escalate(PlayerSession s, EscalationCause cause);
    /** ESCALATED 最短 60s + 静默 30s 冷却；退出回 STANDARD，不回 VERIFIED。 */
    void tickDecay(long nowMs);
    ReputationTier tierOf(PlayerSession s);
    AttestationState stateOf(PlayerSession s);
}
