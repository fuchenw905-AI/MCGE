package io.mcge.core;

/**
 * L0 熔断状态；熔断触发 escalate(BREAKER)，但不进判决链（D010/D015）。
 *
 * D037：熔断必须是**窗口式压制**，不是"每包判一次"。
 * 一旦 trip，在 hold 窗口内所有后续入站包直接丢弃，不再进 FirewallPipeline、
 * 不再打 warning、不再重复加档；窗口结束自动 reset，连接恢复。
 * 否则 PPS 洪水时每包都会触发一次 onBreaker 告警，日志会指数级膨胀。
 */
public final class BreakerState {
    private boolean tripped;
    private long sinceMs;

    public void trip(long nowMs) {
        // 已在窗口内则不重置起点，避免持续洪水无限延长熔断
        if (!tripped) { tripped = true; sinceMs = nowMs; }
    }

    public boolean isTripped() { return tripped; }
    public long sinceMs() { return sinceMs; }

    /** 是否仍处于熔断压制窗口内；窗口到期自动复位。 */
    public boolean isActive(long nowMs, long holdMs) {
        if (!tripped) return false;
        if (nowMs - sinceMs < holdMs) return true;
        reset();
        return false;
    }

    public void reset() { tripped = false; sinceMs = 0L; }
}
