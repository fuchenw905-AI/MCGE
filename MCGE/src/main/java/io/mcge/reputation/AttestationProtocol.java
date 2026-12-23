package io.mcge.reputation;

/** 与 MCGE_NONCE_PROTOCOL.md 逐项对齐的常量；静态自检脚本会核对这些数字。 */
public final class AttestationProtocol {
    private AttestationProtocol() {}

    public static final byte VERSION = 1;
    public static final int PROTOCOL_VERSION = 774;      // 1.21.11
    public static final int NONCE_LEN = 16;
    public static final int MAC_LEN = 16;                // HMAC-SHA256 前 16 字节
    public static final byte PHASE_CONFIG = 0;
    public static final byte PHASE_PLAY_RETRY = 1;
    public static final int MAX_SESSION_ID_LEN = 36;
    public static final int MAX_MOD_VERSION_LEN = 16;
}
