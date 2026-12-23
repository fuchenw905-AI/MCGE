package io.mcge.core;

/** L0 PPS 熔断状态；熔断触发 escalate(BREAKER)，但不进判决链（D010/D015）。 */
public final class BreakerState {
    private boolean tripped;
    private long sinceMs;

    public void trip(long nowMs) { tripped = true; sinceMs = nowMs; }
    public boolean isTripped() { return tripped; }
    public long sinceMs() { return sinceMs; }
    public void reset() { tripped = false; sinceMs = 0L; }
}
