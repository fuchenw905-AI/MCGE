package io.mcge.check;

/**
 * 协议级防火墙补充：**异常包序**检测（纯数学、零依赖、可单测）。
 *
 * Minecraft 1.19+ 的 PlayerDigging / PlayerBlockPlacement 带 sequence，
 * 原版客户端按收到服务端 ack 的顺序严格单调递增。注入挂伪造或重放包时
 * 常出现重复、倒退、超长跳变。本类只做不变量判断，返回是否应丢包。
 *
 * 注意：不同包的 sequence 共用一个计数器，因此按"玩家会话"检查而非按包型。
 * 不做踢/封，CANCEL 由适配层直接 setCancelled，进 status 计数不进处罚链。
 */
public final class PacketOrderGuard {

    /** 允许的最大跳变（网络抖动/批量 ack 留出余量）。 */
    private static final int MAX_JUMP = 64;

    private int last = Integer.MIN_VALUE;
    private int violations;

    /** 返回 true = 该包正常应放行；false = 应丢弃。 */
    public boolean accept(int sequence) {
        if (sequence < 0) { violations++; return false; }
        if (last == Integer.MIN_VALUE) { last = sequence; return true; }
        if (sequence == last) { violations++; return false; }        // 重放
        if (sequence < last) { violations++; return false; }          // 倒退
        if (sequence - last > MAX_JUMP) { violations++; return false; } // 异常跳变
        last = sequence;
        return true;
    }

    public int last() { return last; }
    public int violations() { return violations; }
    public void reset() { last = Integer.MIN_VALUE; violations = 0; }
}
