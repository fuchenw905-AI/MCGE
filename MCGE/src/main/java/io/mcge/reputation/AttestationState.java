package io.mcge.reputation;

/** 与 MCGE_NONCE_PROTOCOL.md §3 状态机一致。 */
public enum AttestationState {
    NEW, PENDING_CHALLENGE, VERIFIED, STANDARD, ESCALATED
}
