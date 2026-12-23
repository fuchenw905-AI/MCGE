package io.mcge.config;

/** 某信誉档的检测力度数值。与 config.yml 的 tiers.* 一一对应。 */
public final class TierProfile {
    private final int transactionMs;
    private final int expensiveSample;
    private final int frames;
    private final long minHoldMs;
    private final long silenceMs;

    public TierProfile(int transactionMs, int expensiveSample, int frames,
                       long minHoldMs, long silenceMs) {
        this.transactionMs = transactionMs;
        this.expensiveSample = expensiveSample;
        this.frames = frames;
        this.minHoldMs = minHoldMs;
        this.silenceMs = silenceMs;
    }

    public int transactionMs() { return transactionMs; }
    public int expensiveSample() { return expensiveSample; }
    public int frames() { return frames; }
    public long minHoldMs() { return minHoldMs; }
    public long silenceMs() { return silenceMs; }
}
