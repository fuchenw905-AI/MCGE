package io.mcge;

import io.mcge.client.AttestCodec;
import io.mcge.client.AttestMac;
import io.mcge.config.McgeConfig;
import io.mcge.core.PlayerSession;
import io.mcge.reputation.*;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 服务端 ↔ 客户端的**逐字节交叉一致性**验收（B5）。
 *
 * 编译时需要把客户端两个零依赖类一起编进来：
 *   java -m jdk.compiler/com.sun.tools.javac.Main -d out \
 *     ../MCGE-Client/src/main/java/io/mcge/client/AttestCodec.java \
 *     ../MCGE-Client/src/main/java/io/mcge/client/AttestMac.java \
 *     ...其余源码...
 *
 * 目的：证明 B5 客户端 mod 与 B3 服务端 Codec/Mac 不会产生不同 MAC 导致 VERIFIED 永远失败。
 */
public final class McgeCrossCheck {

    private static final long T0 = 1_700_000_000_000L;
    private static int pass = 0, fail = 0;

    public static int[] runAll() {
        pass = 0; fail = 0;
        McgeConfig cfg = McgeConfig.defaults();
        byte[] secret = cfg.attest().secret().getBytes(StandardCharsets.UTF_8);
        UUID uuid = UUID.randomUUID();
        String sessionId = "sess-cross-01";

        AttestationChallenge c = new AttestationChallenge((byte) 1, (byte) 1,
                new byte[]{0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15},
                T0, 774, sessionId);

        // 1. 服务端编码 → 客户端解码
        byte[] wire = AttestationCodec.encodeChallenge(c);
        AttestCodec.Challenge cc = AttestCodec.decodeChallenge(wire);
        test("S→C challenge 字段一致", () -> cc.version == c.version && cc.phase == c.phase
                && Arrays.equals(cc.nonce, c.nonce()) && cc.issuedAtMs == c.issuedAtMs
                && cc.protocolVersion == c.protocolVersion && cc.sessionId.equals(c.sessionId));

        // 2. 客户端编码 → 服务端解码
        byte[] wire2 = AttestCodec.encodeChallenge(new AttestCodec.Challenge(
                cc.version, cc.phase, cc.nonce, cc.issuedAtMs, cc.protocolVersion, cc.sessionId));
        AttestationChallenge back = AttestationCodec.decodeChallenge(wire2);
        test("C→S challenge 字节一致", () -> Arrays.equals(wire, wire2)
                && Arrays.equals(back.nonce(), c.nonce()) && back.issuedAtMs == T0);

        // 3. 两端 MAC 必须逐字节相同
        long clientTime = T0 + 123;
        String uuidStr = uuid.toString();
        byte[] macClient = AttestMac.responseMac(secret, cc, uuidStr, "1.0.0", clientTime);
        AttestationResponse shell = new AttestationResponse((byte) 1, c.nonce(), uuidStr,
                774, sessionId, clientTime, "1.0.0", new byte[16]);
        byte[] macServer = MacUtil.compute(secret, c, shell);
        test("双端 MAC 逐字节一致", () -> Arrays.equals(macClient, macServer) && macClient.length == 16);

        // 4. MAC 输入顺序敏感（任一端改字段都不能通过）
        byte[] macOther = AttestMac.responseMac(secret, cc, uuidStr, "9.9.9", clientTime);
        test("双端 MAC 对 modVersion 敏感", () -> !Arrays.equals(macClient, macOther));

        // 5. 客户端编码的 response → 服务端解码 → 通过真实信誉校验拿 VERIFIED
        test("客户端应答可通过服务端校验", () -> {
            AtomicLong clock = new AtomicLong(T0);
            InMemoryNonceStore store = new InMemoryNonceStore();
            DefaultAttestationService svc = new DefaultAttestationService(cfg, store, clock::get);
            PlayerSession s = new PlayerSession(cfg, uuid, sessionId);
            AttestationChallenge issued = svc.issue(s, AttestationProtocol.PHASE_PLAY_RETRY);

            AttestCodec.Challenge issuedClient = AttestCodec.decodeChallenge(
                    AttestationCodec.encodeChallenge(issued));
            long ct = clock.get();
            byte[] mac = AttestMac.responseMac(secret, issuedClient, uuidStr, "1.0.0", ct);
            byte[] respWire = AttestCodec.encodeResponse(new AttestCodec.Response(
                    AttestCodec.VERSION, issuedClient.nonce, uuidStr, AttestCodec.PROTOCOL_VERSION,
                    issuedClient.sessionId, ct, "1.0.0", mac));

            AttestationResponse r = AttestationCodec.decodeResponse(respWire);
            return svc.onResponse(s, r) && s.tier() == io.mcge.reputation.ReputationTier.VERIFIED;
        });

        // 6. 常量一致
        test("协议常量双端一致", () -> AttestCodec.VERSION == AttestationProtocol.VERSION
                && AttestCodec.PROTOCOL_VERSION == AttestationProtocol.PROTOCOL_VERSION
                && AttestCodec.NONCE_LEN == AttestationProtocol.NONCE_LEN
                && AttestCodec.MAC_LEN == AttestationProtocol.MAC_LEN
                && AttestCodec.MAX_SESSION_ID_LEN == AttestationProtocol.MAX_SESSION_ID_LEN
                && AttestCodec.MAX_MOD_VERSION_LEN == AttestationProtocol.MAX_MOD_VERSION_LEN);

        // 7. 两端都拒绝截断/尾随/超大包
        test("双端拒绝截断包", () -> {
            boolean a = false, b = false;
            try { AttestationCodec.decodeChallenge(new byte[]{1, 2}); } catch (AttestationCodec.CodecException e) { a = true; }
            try { AttestCodec.decodeChallenge(new byte[]{1, 2}); } catch (AttestCodec.CodecException e) { b = true; }
            return a && b;
        });

        System.out.println("== B5 crossCheck: " + pass + " passed, " + fail + " failed ==");
        return new int[]{pass, fail};
    }

    private interface Case { boolean run(); }
    private static void test(String name, Case c) {
        try { if (c.run()) { pass++; System.out.println("PASS " + name); }
              else { fail++; System.out.println("FAIL " + name); } }
        catch (Throwable t) { fail++; System.out.println("FAIL " + name + " (threw " + t + ")"); }
    }
}
