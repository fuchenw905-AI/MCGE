package io.mcge.reputation;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * nonce 协议线格式编解码器（D020 字节编码规则的可执行定义）。
 *
 * 零外部依赖；B5 客户端 Fabric mod 与服务端适配层共用同一套规则，
 * 避免两端各写一份解析导致 MAC 不一致。
 *
 * Challenge · S→C
 *   version:u8 | phase:u8 | nonce:16 raw | issuedAtMs:i64 | protocolVersion:i32 | sessionId:String
 * Response · C→S
 *   version:u8 | nonce:16 raw | uuid:String | protocolVersion:i32 | sessionId:String
 *   | clientTimeMs:i64 | modVersion:String | mac:16 raw
 * String = UTF-8 字节 + 4 字节大端长度前缀。
 */
public final class AttestationCodec {
    private AttestationCodec() {}

    public static final int MAX_PACKET_BYTES = 4096;

    /** 解析失败一律抛 CodecException，绝不静默吞异常（B2 已修的旧毛病不复发）。 */
    public static final class CodecException extends IllegalArgumentException {
        public CodecException(String msg) { super(msg); }
    }

    private static final class Reader {
        private final byte[] b;
        private int p;
        Reader(byte[] b) { this.b = b; }
        int u8() { need(1); return b[p++] & 0xff; }
        byte[] raw(int n) { need(n); byte[] r = new byte[n]; System.arraycopy(b, p, r, 0, n); p += n; return r; }
        int i32() { need(4); int v = ((b[p] & 0xff) << 24) | ((b[p + 1] & 0xff) << 16) | ((b[p + 2] & 0xff) << 8) | (b[p + 3] & 0xff); p += 4; return v; }
        long i64() { need(8); long v = 0; for (int i = 0; i < 8; i++) v = (v << 8) | (b[p + i] & 0xffL); p += 8; return v; }
        String str(int maxLen) {
            int n = i32();
            if (n < 0 || n > maxLen || n > MAX_PACKET_BYTES) throw new CodecException("string length out of range: " + n);
            need(n);
            String s = new String(b, p, n, StandardCharsets.UTF_8);
            p += n;
            return s;
        }
        void end() { if (p != b.length) throw new CodecException("trailing bytes: " + (b.length - p)); }
        private void need(int n) { if (n < 0 || p + n > b.length) throw new CodecException("truncated packet"); }
    }

    // ---------- Challenge ----------
    public static byte[] encodeChallenge(AttestationChallenge c) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(c.version & 0xff);
        o.write(c.phase & 0xff);
        o.write(c.nonce(), 0, c.nonce().length);
        writeLong(o, c.issuedAtMs);
        writeInt(o, c.protocolVersion);
        writeString(o, c.sessionId);
        return o.toByteArray();
    }

    public static AttestationChallenge decodeChallenge(byte[] data) {
        if (data == null || data.length > MAX_PACKET_BYTES) throw new CodecException("bad challenge size");
        Reader r = new Reader(data);
        int version = r.u8();
        int phase = r.u8();
        byte[] nonce = r.raw(AttestationProtocol.NONCE_LEN);
        long issued = r.i64();
        int proto = r.i32();
        String sessionId = r.str(AttestationProtocol.MAX_SESSION_ID_LEN);
        r.end();
        return new AttestationChallenge((byte) version, (byte) phase, nonce, issued, proto, sessionId);
    }

    // ---------- Response ----------
    public static byte[] encodeResponse(AttestationResponse r) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(r.version & 0xff);
        o.write(r.nonce(), 0, r.nonce().length);
        writeString(o, r.uuid);
        writeInt(o, r.protocolVersion);
        writeString(o, r.sessionId);
        writeLong(o, r.clientTimeMs);
        writeString(o, r.modVersion);
        o.write(r.mac(), 0, r.mac().length);
        return o.toByteArray();
    }

    public static AttestationResponse decodeResponse(byte[] data) {
        if (data == null || data.length > MAX_PACKET_BYTES) throw new CodecException("bad response size");
        Reader r = new Reader(data);
        int version = r.u8();
        byte[] nonce = r.raw(AttestationProtocol.NONCE_LEN);
        String uuid = r.str(64);
        int proto = r.i32();
        String sessionId = r.str(AttestationProtocol.MAX_SESSION_ID_LEN);
        long clientTime = r.i64();
        String modVersion = r.str(AttestationProtocol.MAX_MOD_VERSION_LEN);
        byte[] mac = r.raw(AttestationProtocol.MAC_LEN);
        r.end();
        return new AttestationResponse((byte) version, nonce, uuid, proto,
                sessionId, clientTime, modVersion, mac);
    }

    // ---------- 编码基础 ----
    private static void writeString(ByteArrayOutputStream o, String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        writeInt(o, b.length);
        o.write(b, 0, b.length);
    }
    private static void writeInt(ByteArrayOutputStream o, int v) {
        o.write((v >>> 24) & 0xff); o.write((v >>> 16) & 0xff);
        o.write((v >>> 8) & 0xff);  o.write(v & 0xff);
    }
    private static void writeLong(ByteArrayOutputStream o, long v) {
        for (int i = 7; i >= 0; i--) o.write((int) ((v >>> (i * 8)) & 0xff));
    }
}
