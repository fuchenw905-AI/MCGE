package io.mcge.firewall;

import java.util.ArrayDeque;

/** 1 秒滑窗包到达时刻记录；纯时间戳，无外部依赖。 */
public final class PpsBudget {
    private final ArrayDeque<Long> arrivals = new ArrayDeque<>();

    public void add(long nowMs) { arrivals.addLast(nowMs); }

    public int countWithin(long nowMs, long windowMs) {
        while (!arrivals.isEmpty() && nowMs - arrivals.peekFirst() > windowMs) arrivals.pollFirst();
        return arrivals.size();
    }

    public void clear() { arrivals.clear(); }
}
