package io.mcge.check;

/**
 * 协议级防火墙补充：**异常包序**检测（纯数学、零依赖、可单测）。
 *
 * D042 实机修正：1.21.11 的 PLAYER_DIGGING 与 PLAYER_BLOCK_PLACEMENT
 * 各自维护独立的 sequence 计数器，且同一次挖掘动作的 START / FINISH
 * 可能携带相同 sequence。旧版用**一个全局守卫**并拒绝相等值，
 * 导致 1378 个挖掘包里 688 个被误判丢包（diag ⑨/⑩ 实证）。
 *
 * 现在：
 * - 按包型各自一个 Guard 实例（由 CheckState 持有两个）
 * - **允许相等**（幂等重放不构成攻击面）
 * - 只拒绝负数 / 明显倒退 / 超出放宽后的跳变上限
 * - 跳变上限放宽到 1024（批量 ack、客户端重连后继续）
 */
public final class PacketOrderGuard {

    /** 放宽后的最大跳变；超过才视为异常。 */
    private static final int MAX_JUMP = 1024;
    /** 允许的倒退容差（客户端可能因 ack 乱序重发旧序号）。 */
    private static final int BACKWARD_TOLERANCE = 8;

    private int last = Integer.MIN_VALUE;
    private int violations;

    /** 返回 true = 该包正常应放行；false = 应丢弃。 */
    public boolean accept(int sequence) {
        if (sequence < 0) { violations++; return false; }
        if (last == Integer.MIN_VALUE) { last = sequence; return true; }
        if (sequence == last) return true;                    // 幂等重放：放行
        if (sequence < last) {
            // 明显倒退才拒绝；小幅乱序容忍
            if (last - sequence > BACKWARD_TOLERANCE) { violations++; return false; }
            return true;
        }
        if (sequence - last > MAX_JUMP) { violations++; return false; }
        last = sequence;
        return true;
    }

    public int last() { return last; }
    public int violations() { return violations; }
    public void reset() { last = Integer.MIN_VALUE; violations = 0; }
}
