package io.mcge.verdict;

import io.mcge.core.Frame;
import io.mcge.core.PlayerSession;
import io.mcge.core.Verdict;
import io.mcge.reputation.ReputationTier;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 服务端自证证据包（D006/D007）。短码 #A1B2C3 写进 ban reason 同时落包，
 * 管理 `/mcge case A1B2C3` 一敲就出人话摘要。
 * **不依赖客户端截图**：20s 截图只是引导 + 防旧图复用，判据是本包。
 */
public final class CaseEvidence {

    private static final char[] ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray();
    private final SecureRandom rng = new SecureRandom();
    private final Map<String, Case> cases = new ConcurrentHashMap<>();

    public static final class Entry {
        public final long atMs;
        public final String checkId;
        public final Verdict verdict;
        public final long seq;
        public final double dx, dy, dz;
        public Entry(long atMs, String checkId, Verdict verdict, Frame f) {
            this.atMs = atMs;
            this.checkId = checkId;
            this.verdict = verdict;
            this.seq = f == null ? -1 : f.seq;
            this.dx = f == null ? 0 : f.dx;
            this.dy = f == null ? 0 : f.dy;
            this.dz = f == null ? 0 : f.dz;
        }
    }

    public static final class Case {
        public final String code;
        public final java.util.UUID uuid;
        public final long openedAtMs;
        public final ReputationTier tier;
        public final String initialCheck;
        public final List<Entry> entries = Collections.synchronizedList(new ArrayList<>());
        public long rttMs;
        public double tps;

        Case(String code, java.util.UUID uuid, long openedAtMs, ReputationTier tier, String initialCheck) {
            this.code = code;
            this.uuid = uuid;
            this.openedAtMs = openedAtMs;
            this.tier = tier;
            this.initialCheck = initialCheck;
        }
    }

    public String open(PlayerSession s, String checkId, long nowMs) {
        String code = newCode();
        cases.put(code, new Case(code, s.uuid(), nowMs, s.tier(), checkId));
        return code;
    }

    public void append(String code, Frame f, Verdict v, long nowMs, String checkId) {
        Case c = cases.get(code);
        if (c == null) return;
        c.entries.add(new Entry(nowMs, checkId, v, f));
    }

    public void annotate(String code, long rttMs, double tps) {
        Case c = cases.get(code);
        if (c == null) return;
        c.rttMs = rttMs;
        c.tps = tps;
    }

    /** /mcge case 用的人话摘要；不含任何客户端上报的画面。 */
    public String summary(String code) {
        Case c = cases.get(normalize(code));
        if (c == null) return "未找到案件 " + code;
        StringBuilder sb = new StringBuilder();
        sb.append("案件 #").append(c.code).append('\n')
          .append("玩家 ").append(c.uuid).append(" / 档位 ").append(c.tier).append('\n')
          .append("触发 ").append(c.initialCheck).append(" / 帧 ").append(c.entries.size()).append('\n')
          .append("RTT ").append(c.rttMs).append("ms / TPS ").append(c.tps).append('\n');
        int n = Math.min(8, c.entries.size());
        for (int i = 0; i < n; i++) {
            Entry e = c.entries.get(i);
            sb.append("  ").append(e.atMs).append(' ').append(e.checkId).append(' ')
              .append(e.verdict).append(" seq=").append(e.seq).append('\n');
        }
        return sb.toString();
    }

    public Case get(String code) { return cases.get(normalize(code)); }

    /** 批量回滚：按展示名前缀 + 时间段撤销案件（D006 配套）。 */
    public List<String> rollback(long fromMs, long toMs) {
        List<String> removed = new ArrayList<>();
        for (Map.Entry<String, Case> e : cases.entrySet()) {
            long t = e.getValue().openedAtMs;
            if (t >= fromMs && t <= toMs) { removed.add(e.getKey()); cases.remove(e.getKey()); }
        }
        return removed;
    }

    public int size() { return cases.size(); }

    private String normalize(String code) {
        if (code == null) return "";
        return code.startsWith("#") ? code.substring(1).toUpperCase() : code.toUpperCase();
    }

    private String newCode() {
        char[] c = new char[6];
        for (int i = 0; i < c.length; i++) c[i] = ALPHABET[rng.nextInt(ALPHABET.length)];
        String s = new String(c);
        return cases.containsKey(s) ? newCode() : s;
    }
}
