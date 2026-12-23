package io.mcge.client;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * 与服务端 `io.mcge.reputation.AttestationCodec` **逐字节一致**的线格式实现（D020/D025）。
 * 本文件零外部依赖，可在沙盒与服务端做交叉字节一致性自测。
 *
 * Challenge · S→C
 *   version:u8 | phase:u8 | nonce:16 raw | issuedAtMs:i64 | protocolVersion:i32 | sessionId:String
 * Response · C→S
 *   version:u8 | nonce:16 raw | uuid:String | protocolVersion:i32 | sessionId:String
 *   | clientTimeMs:i64 | modVersion:String | mac:16 raw
 * String = UTF-8 字节 + 4 字节大端长度前缀。
 */
public final class AttestCodec {
    private AttestCodec() {}

    public static final int MAX_PACKET_BYTES = 4096;
    public static final int NONCE_LEN = 16;
    public static final int MAC_LEN = 16;
    public static final int MAX_SESSION_ID_LEN = 36;
    public static final int MAX_MOD_VERSION_LEN = 16;
    public static final byte VERSION = 1;
    public static final int PROTOCOL_VERSION = 774;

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

    public static final class Challenge {
        public final byte version, phase;
        public final byte[] nonce;
        public final long issuedAtMs;
        public final int protocolVersion;
        public final String sessionId;
        public Challenge(byte version, byte phase, byte[] nonce, long issuedAtMs, int protocolVersion, String sessionId) {
            this.version = version; this.phase = phase;
            this.nonce = nonce.clone();
            this.issuedAtMs = issuedAtMs; this.protocolVersion = protocolVersion; this.sessionId = sessionId;
        }
    }

    public static final class Response {
        public final byte version;
        public final byte[] nonce;
        public final String uuid;
        public final int protocolVersion;
        public final String sessionId;
        public final long clientTimeMs;
        public final String modVersion;
        public final byte[] mac;
        public Response(byte version, byte[] nonce, String uuid, int protocolVersion,
                        String sessionId, long clientTimeMs, String modVersion, byte[] mac) {
            this.version = version; this.nonce = nonce.clone(); this.uuid = uuid;
            this.protocolVersion = protocolVersion; this.sessionId = sessionId;
            this.clientTimeMs = clientTimeMs; this.modVersion = modVersion; this.mac = mac.clone();
        }
    }

    public static byte[] encodeChallenge(Challenge c) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(c.version & 0xff);
        o.write(c.phase & 0xff);
        o.write(c.nonce, 0, c.nonce.length);
        writeLong(o, c.issuedAtMs);
        writeInt(o, c.protocolVersion);
        writeString(o, c.sessionId);
        return o.toByteArray();
    }

    public static Challenge decodeChallenge(byte[] data) {
        if (data == null || data.length > MAX_PACKET_BYTES) throw new CodecException("bad challenge size");
        Reader r = new Reader(data);
        int version = r.u8(), phase = r.u8();
        byte[] nonce = r.raw(NONCE_LEN);
        long issued = r.i64();
        int proto = r.i32();
        String sessionId = r.str(MAX_SESSION_ID_LEN);
        r.end();
        return new Challenge((byte) version, (byte) phase, nonce, issued, proto, sessionId);
    }

    public static byte[] encodeResponse(Response x) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(x.version & 0xff);
        o.write(x.nonce, 0, x.nonce.length);
        writeString(o, x.uuid);
        writeInt(o, x.protocolVersion);
        writeString(o, x.sessionId);
        writeLong(o, x.clientTimeMs);
        writeString(o, x.modVersion);
        o.write(x.mac, 0, x.mac.length);
        return o.toByteArray();
    }

    public static Response decodeResponse(byte[] data) {
        if (data == null || data.length > MAX_PACKET_BYTES) throw new CodecException("bad response size");
        Reader r = new Reader(data);
        int version = r.u8();
        byte[] nonce = r.raw(NONCE_LEN);
        String uuid = r.str(64);
        int proto = r.i32();
        String sessionId = r.str(MAX_SESSION_ID_LEN);
        long clientTime = r.i64();
        String modVersion = r.str(MAX_MOD_VERSION_LEN);
        byte[] mac = r.raw(MAC_LEN);
        r.end();
        return new Response((byte) version, nonce, uuid, proto, sessionId, clientTime, modVersion, mac);
    }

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
