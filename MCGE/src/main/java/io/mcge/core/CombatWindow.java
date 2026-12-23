package io.mcge.core;

/** attack / swing / 玩家受伤开窗，末次战斗 +10s 关闭（D004）。 */
public final class CombatWindow {
    private static final long HOLD_MS = 10_000L;
    private long lastCombatMs = Long.MIN_VALUE;

    public void noteCombat(long nowMs) { lastCombatMs = nowMs; }
    public boolean isOpen(long nowMs) {
        return lastCombatMs != Long.MIN_VALUE && nowMs - lastCombatMs <= HOLD_MS;
    }
    public void close() { lastCombatMs = Long.MIN_VALUE; }
    public long lastCombatMs() { return lastCombatMs; }
}
