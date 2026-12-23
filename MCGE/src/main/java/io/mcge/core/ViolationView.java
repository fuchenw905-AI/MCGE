package io.mcge.core;

import java.util.ArrayDeque;

/** HARD 10 分钟滑窗计数（D006）。B4 的 ViolationLedger 在此之上加踢/封计数。 */
public final class ViolationView {
    private static final long WINDOW_MS = 600_000L;
    private final ArrayDeque<Long> hard = new ArrayDeque<>();

    public void addHard(long nowMs) { hard.addLast(nowMs); }

    public int hardInWindow(long nowMs) {
        while (!hard.isEmpty() && nowMs - hard.peekFirst() > WINDOW_MS) hard.pollFirst();
        return hard.size();
    }

    public void decay(long nowMs) { hardInWindow(nowMs); }

    /** 触发一次踢后清掉本次滑窗计数，避免同一窗口反复踢（B4）。 */
    public void clearWindow() { hard.clear(); }
}
