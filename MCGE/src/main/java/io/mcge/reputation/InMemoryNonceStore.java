package io.mcge.reputation;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** 每会话最多 1 个活跃 challenge；B4 可换带清理任务的持久化实现。 */
public final class InMemoryNonceStore implements NonceStore {
    private final ConcurrentMap<String, Pending> byNonce = new ConcurrentHashMap<>();

    private static String key(byte[] nonce) {
        StringBuilder sb = new StringBuilder(nonce.length * 2);
        for (byte b : nonce) sb.append(String.format("%02x", b & 0xff));
        return sb.toString();
    }

    @Override
    public Pending put(AttestationChallenge c) {
        Pending p = new Pending(c);
        byNonce.put(key(c.nonce()), p);
        return p;
    }

    @Override
    public Pending consume(byte[] nonce, String sessionId) {
        String k = key(nonce);
        Pending p = byNonce.get(k);
        if (p == null) return null;
        if (!p.challenge.sessionId.equals(sessionId)) return null;
        if (!p.consume()) return null;      // 已被消费 = 重放
        byNonce.remove(k, p);
        return p;
    }

    @Override
    public boolean isLive(byte[] nonce) {
        Pending p = byNonce.get(key(nonce));
        return p != null && !p.isConsumed();
    }

    public int size() { return byNonce.size(); }
}
