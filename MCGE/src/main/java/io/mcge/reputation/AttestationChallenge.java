package io.mcge.reputation;

import java.util.Arrays;

/** S→C Challenge。B2 实装用等价 final class 取代接口草图中的 record（D018）。 */
public final class AttestationChallenge {
    public final byte version;
    public final byte phase;
    private final byte[] nonce;
    public final long issuedAtMs;
    public final int protocolVersion;
    public final String sessionId;

    public AttestationChallenge(byte version, byte phase, byte[] nonce,
                                long issuedAtMs, int protocolVersion, String sessionId) {
        this.version = version;
        this.phase = phase;
        this.nonce = Arrays.copyOf(nonce, nonce.length);
        this.issuedAtMs = issuedAtMs;
        this.protocolVersion = protocolVersion;
        this.sessionId = sessionId;
    }

    public byte[] nonce() { return Arrays.copyOf(nonce, nonce.length); }

    /** 补发用：同一 nonce、同一 issuedAtMs，仅 phase 改为 1，pending 不重置。 */
    public AttestationChallenge asRetry() {
        return new AttestationChallenge(version, AttestationProtocol.PHASE_PLAY_RETRY,
                nonce, issuedAtMs, protocolVersion, sessionId);
    }
}
