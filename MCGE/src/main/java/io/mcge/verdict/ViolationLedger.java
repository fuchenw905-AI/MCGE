package io.mcge.verdict;

import io.mcge.core.PlayerSession;

/** VL 时间衰减记账（D006/D010）。 */
public interface ViolationLedger {
    void add(PlayerSession s, String checkId, long nowMs);
    int hardInWindow(PlayerSession s, long nowMs);
    void decay(long nowMs);
}

/** 纯计算默认实现，复用 core.ViolationView 的 10 分钟滑窗。 */
final class SimpleViolationLedger implements ViolationLedger {
    @Override
    public void add(PlayerSession s, String checkId, long nowMs) {
        s.vl().addHard(nowMs);
    }
    @Override
    public int hardInWindow(PlayerSession s, long nowMs) {
        return s.vl().hardInWindow(nowMs);
    }
    @Override
    public void decay(long nowMs) { /* ViolationView 在查询时自行清理，无需全局扫描 */ }
}
