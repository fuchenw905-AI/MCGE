package io.mcge.reputation;

/** B2 实装签名与 MCGE_API_DRAFT.md 一致。 */
public interface NonceStore {
    Pending put(AttestationChallenge c);
    /** 原子消费：nonce + sessionId 双匹配，失败返回 null。 */
    Pending consume(byte[] nonce, String sessionId);
    boolean isLive(byte[] nonce);
}
