package io.mcge.verdict;

/** A 只告警（原版基线零 HARD 是硬红线）→ B setback → C 踢 → D 封，每段可原路退回（D006）。 */
public enum GrayStage {
    A, B, C, D;

    public boolean allowSetback() { return this.ordinal() >= B.ordinal(); }
    public boolean allowKick() { return this.ordinal() >= C.ordinal(); }
    public boolean allowBan() { return this.ordinal() >= D.ordinal(); }
}
