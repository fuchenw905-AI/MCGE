package io.mcge.reputation;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;

/**
 * HMAC-SHA256 前 16 字节。密钥在客户端 jar 内必然可逆向（D008），
 * 因此 MAC 通过只代表「信誉降采样」，不代表身份可信、不代表免检。
 *
 * 字节编码（与 MCGE_NONCE_PROTOCOL.md §2 一致，B5 客户端 mod 必须逐字节一致）：
 *   u8 / 16 字节 raw / int→4 字节大端 / long→8 字节大端 /
 *   String→UTF-8 字节 + 4 字节大端长度前缀（消除变长字段歧义）
 */
public final class MacUtil {
    private MacUtil() {}
    private static final String ALGO = "HmacSHA256";

    /** MAC 输入顺序：version || nonce || uuid || protocolVersion || sessionId || issuedAtMs || clientTimeMs || modVersion */
    public static byte[] buildInput(AttestationChallenge c, AttestationResponse r) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(r.version & 0xff);
        writeRaw(o, c.nonce());
        writeString(o, r.uuid);
        writeInt(o, r.protocolVersion);
        writeString(o, r.sessionId);
        writeLong(o, c.issuedAtMs);
        writeLong(o, r.clientTimeMs);
        writeString(o, r.modVersion);
        return o.toByteArray();
    }

    public static byte[] compute(byte[] secret, AttestationChallenge c, AttestationResponse r) {
        try {
            Mac mac = Mac.getInstance(ALGO);
            mac.init(new SecretKeySpec(secret, ALGO));
            return Arrays.copyOf(mac.doFinal(buildInput(c, r)), AttestationProtocol.MAC_LEN);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }

    /** 常量时间比较（协议校验清单第 7 条）。 */
    public static boolean constantTimeEquals(byte[] a, byte[] b) {
        return MessageDigest.isEqual(a, b);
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
