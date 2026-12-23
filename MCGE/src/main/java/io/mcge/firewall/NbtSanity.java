package io.mcge.firewall;

import io.mcge.config.McgeConfig;
import io.mcge.core.PlayerSession;
import io.mcge.core.Verdict;

import java.util.ArrayDeque;

/**
 * 「大量 NBT」的落地形态：不做单点直封，改**每秒累计字节预算 + 熔断**。
 *
 * 合法撞车点（成书 / 铁砧 / 潜影盒 / 命令方块）确实会发大 NBT，
 * 因此不靠单包大小判挂，靠**每秒累计速率**：正常玩家偶尔一次大包不会持续超预算，
 * 暴力挂持续灌 NBT 才会把 1 秒窗口打满 → BREAKER（熔断），随后由信誉层 ESCALATED。
 *
 * 纯计算、零外部依赖；时间由 FrameMeta.nowMs 注入，便于单测控时。
 */
public final class NbtSanity implements FirewallCheck {

    /** 每秒累计记录：(时刻, 字节数)。 */
    public static final class Budget {
        private final ArrayDeque<long[]> entries = new ArrayDeque<>();
        private long sum;

        public void add(long nowMs, int bytes) {
            entries.addLast(new long[]{nowMs, bytes});
            sum += bytes;
        }

        public long sumWithin(long nowMs, long windowMs) {
            while (!entries.isEmpty() && nowMs - entries.peekFirst()[0] > windowMs) {
                sum -= entries.pollFirst()[1];
            }
            return sum;
        }

        public void clear() { entries.clear(); sum = 0; }
        public int size() { return entries.size(); }
    }

    private static final long WINDOW_MS = 1000L;

    @Override
    public String id() { return "NbtFlood"; }

    @Override
    public Verdict check(McgeConfig cfg, PlayerSession s, FrameMeta m) {
        if (!m.hasNbt || m.nbtBytes <= 0) return Verdict.PASS;
        Budget b = s.nbtBudget();
        b.add(m.nowMs, m.nbtBytes);
        long used = b.sumWithin(m.nowMs, WINDOW_MS);
        if (used > cfg.firewall().nbtBytesPerSecond()) return Verdict.BREAKER;
        return Verdict.PASS;
    }
}
