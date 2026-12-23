package io.mcge.reputation;

import java.util.Arrays;

/** C→S Response。clientTimeMs 仅诊断，不作判据。 */
public final class AttestationResponse {
    public final byte version;
    private final byte[] nonce;
    public final String uuid;
    public final int protocolVersion;
    public final String sessionId;
    public final long clientTimeMs;
    public final String modVersion;
    private final byte[] mac;

    public AttestationResponse(byte version, byte[] nonce, String uuid, int protocolVersion,
                               String sessionId, long clientTimeMs, String modVersion, byte[] mac) {
        this.version = version;
        this.nonce = Arrays.copyOf(nonce, nonce.length);
        this.uuid = uuid;
        this.protocolVersion = protocolVersion;
        this.sessionId = sessionId;
        this.clientTimeMs = clientTimeMs;
        this.modVersion = modVersion;
        this.mac = Arrays.copyOf(mac, mac.length);
    }

    public byte[] nonce() { return Arrays.copyOf(nonce, nonce.length); }
    public byte[] mac() { return Arrays.copyOf(mac, mac.length); }
}
