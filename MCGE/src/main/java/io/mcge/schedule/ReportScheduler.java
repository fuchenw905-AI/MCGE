package io.mcge.schedule;

import java.util.UUID;

/** /report 入口：冷却 / 去重 / 权重，防被用来刷对手（D015）。 */
public interface ReportScheduler {
    /** 通过返回 true；调用方随后执行 escalate(REPORT)。 */
    boolean accept(UUID reporter, UUID target, int weight, long nowMs);
    void decay(long nowMs);
}
