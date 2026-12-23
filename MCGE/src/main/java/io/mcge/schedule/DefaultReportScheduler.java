package io.mcge.schedule;

import io.mcge.config.McgeConfig;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 举报冷却 60s/人、去重 10min、最低权重 1（D015）。
 * 权重由 Bukkit 适配层按 LuckPerms 组注入；抽象层不读权限插件。
 */
public final class DefaultReportScheduler implements ReportScheduler {

    private final McgeConfig cfg;
    private final Map<UUID, Long> lastReportByReporter = new ConcurrentHashMap<>();
    private final Map<String, Long> lastPair = new ConcurrentHashMap<>();

    public DefaultReportScheduler(McgeConfig cfg) { this.cfg = cfg; }

    @Override
    public boolean accept(UUID reporter, UUID target, int weight, long nowMs) {
        if (reporter == null || target == null || reporter.equals(target)) return false;
        if (weight < cfg.report().minWeight()) return false;

        Long last = lastReportByReporter.get(reporter);
        if (last != null && nowMs - last < cfg.report().cooldownMs()) return false;

        String pair = reporter + "|" + target;
        Long lp = lastPair.get(pair);
        if (lp != null && nowMs - lp < cfg.report().dedupMs()) return false;

        lastReportByReporter.put(reporter, nowMs);
        lastPair.put(pair, nowMs);
        return true;
    }

    @Override
    public void decay(long nowMs) {
        long dedup = cfg.report().dedupMs();
        lastPair.entrySet().removeIf(e -> nowMs - e.getValue() > dedup);
        long cd = cfg.report().cooldownMs();
        lastReportByReporter.entrySet().removeIf(e -> nowMs - e.getValue() > cd);
    }
}
