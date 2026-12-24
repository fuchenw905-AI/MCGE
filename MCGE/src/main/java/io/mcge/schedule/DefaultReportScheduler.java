package io.mcge.schedule;

import io.mcge.config.McgeConfig;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 举报冷却 60s/人、去重 10min、最低权重 1（D015）。
 * 权重由 Bukkit 适配层按 LuckPerms 组注入；抽象层不读权限插件。
 *
 * D037：accept() 只返回 boolean，命令层无法区分"权限不足 / 冷却 / 去重 / 自举报"，
 * 统一提示"过于频繁或权重不足"会误导服主去配 LP。现补 evaluate() 返回精确原因与剩余毫秒。
 */
public final class DefaultReportScheduler implements ReportScheduler {

    /** 拒绝原因，供命令层翻译成人话。 */
    public enum Reason { OK, SELF, WEIGHT, COOLDOWN, DEDUP, NULL, EXEMPT }

    public static final class Decision {
        private final boolean accepted;
        private final Reason reason;
        private final long waitMs;
        public Decision(boolean accepted, Reason reason, long waitMs) {
            this.accepted = accepted; this.reason = reason; this.waitMs = waitMs;
        }
        public boolean accepted() { return accepted; }
        public Reason reason() { return reason; }
        public long waitMs() { return waitMs; }
    }

    private final McgeConfig cfg;
    private final Map<UUID, Long> lastReportByReporter = new ConcurrentHashMap<>();
    private final Map<String, Long> lastPair = new ConcurrentHashMap<>();

    public DefaultReportScheduler(McgeConfig cfg) { this.cfg = cfg; }

    /** 不产生副作用的判定 + 通过时登记，返回精确结果。 */
    public Decision evaluate(UUID reporter, UUID target, int weight, long nowMs) {
        if (reporter == null || target == null) return new Decision(false, Reason.NULL, 0);
        if (reporter.equals(target)) return new Decision(false, Reason.SELF, 0);
        if (weight < cfg.report().minWeight())
            return new Decision(false, Reason.WEIGHT, 0);

        Long last = lastReportByReporter.get(reporter);
        if (last != null && nowMs - last < cfg.report().cooldownMs())
            return new Decision(false, Reason.COOLDOWN, cfg.report().cooldownMs() - (nowMs - last));

        String pair = reporter + "|" + target;
        Long lp = lastPair.get(pair);
        if (lp != null && nowMs - lp < cfg.report().dedupMs())
            return new Decision(false, Reason.DEDUP, cfg.report().dedupMs() - (nowMs - lp));

        lastReportByReporter.put(reporter, nowMs);
        lastPair.put(pair, nowMs);
        return new Decision(true, Reason.OK, 0);
    }

    @Override
    public boolean accept(UUID reporter, UUID target, int weight, long nowMs) {
        return evaluate(reporter, target, weight, nowMs).accepted();
    }

    @Override
    public void decay(long nowMs) {
        long dedup = cfg.report().dedupMs();
        lastPair.entrySet().removeIf(e -> nowMs - e.getValue() > dedup);
        long cd = cfg.report().cooldownMs();
        lastReportByReporter.entrySet().removeIf(e -> nowMs - e.getValue() > cd);
    }
}
