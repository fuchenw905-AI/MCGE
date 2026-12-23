package io.mcge.client;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;

/**
 * 与服务端 `io.mcge.reputation.MacUtil` **逐字节一致**的 HMAC-SHA256 前 16 字节实现（D020）。
 * 零外部依赖；密钥在客户端 jar 内必然可逆向（D008），因此 VERIFIED 只省开销，
 * 不免检、不免回拉、不免封、不作证据。
 */
public final class AttestMac {
    private AttestMac() {}
    private static final String ALGO = "HmacSHA256";

    /** 与服务端 buildInput 顺序完全一致：version || nonce || uuid || protocolVersion || sessionId || issuedAtMs || clientTimeMs || modVersion */
    public static byte[] buildInput(AttestCodec.Challenge c, byte version, String uuid,
                                    int protocolVersion, String sessionId,
                                    long clientTimeMs, String modVersion) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(version & 0xff);
        writeRaw(o, c.nonce);           // 服务端存的 challenge 值
        writeString(o, uuid);
        writeInt(o, protocolVersion);
        writeString(o, sessionId);
        writeLong(o, c.issuedAtMs);
        writeLong(o, clientTimeMs);
        writeString(o, modVersion);
        return o.toByteArray();
    }

    public static byte[] compute(byte[] secret, byte[] input) {
        try {
            Mac mac = Mac.getInstance(ALGO);
            mac.init(new SecretKeySpec(secret, ALGO));
            return Arrays.copyOf(mac.doFinal(input), AttestCodec.MAC_LEN);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }

    /** 便捷入口：直接算出应答 MAC。 */
    public static byte[] responseMac(byte[] secret, AttestCodec.Challenge c, String uuid,
                                     String modVersion, long clientTimeMs) {
        return compute(secret, buildInput(c, AttestCodec.VERSION, uuid,
                AttestCodec.PROTOCOL_VERSION, c.sessionId, clientTimeMs, modVersion));
    }

    private static void writeRaw(ByteArrayOutputStream o, byte[] b) { o.write(b, 0, b.length); }
    private static void writeString(ByteArrayOutputStream o, String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        writeInt(o, b.length);
        writeRaw(o, b);
    }
    private static void writeInt(ByteArrayOutputStream o, int v) {
        o.write((v >>> 24) & 0xff); o.write((v >>> 16) & 0xff);
        o.write((v >>> 8) & 0xff);  o.write(v & 0xff);
    }
    private static void writeLong(ByteArrayOutputStream o, long v) {
        for (int i = 7; i >= 0; i--) o.write((int) ((v >>> (i * 8)) & 0xff));
    }
}
