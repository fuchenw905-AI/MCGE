package io.mcge.firewall;

import io.mcge.config.McgeConfig;
import io.mcge.core.PlayerSession;
import io.mcge.core.Verdict;

/**
 * 畸形包检测：在 Netty 前置层拦截原版客户端永远不会发出的值。
 * 判据全部是「不变量」，与玩法无关，因此误报面最小、可立即 CANCEL。
 * 超大 payload 归 BREAKER（熔断），不进处罚链但触发 ESCALATED（D015）。
 */
public final class MalformedPacketCheck implements FirewallCheck {

    /** 原版世界边界；超出即不可能由正常客户端产生。 */
    public static final double MAX_ABS_COORD = 30_000_000.0;
    private static final int FACE_MIN = 0, FACE_MAX = 5;
    private static final int STATE_MIN = 0, STATE_MAX = 4;

    @Override
    public String id() { return "MalformedPacket"; }

    @Override
    public Verdict check(McgeConfig cfg, PlayerSession s, FrameMeta m) {
        // NaN / Inf：网络线程纯数学判断，无 Bukkit 调用
        if (!finite(m.x) || !finite(m.y) || !finite(m.z)
                || !finite(m.yaw) || !finite(m.pitch)) return Verdict.CANCEL;
        if (m.hasCursor && (!finite(m.cursorX) || !finite(m.cursorY) || !finite(m.cursorZ)))
            return Verdict.CANCEL;

        // 溢出坐标
        if (Math.abs(m.x) > MAX_ABS_COORD || Math.abs(m.y) > MAX_ABS_COORD
                || Math.abs(m.z) > MAX_ABS_COORD) return Verdict.CANCEL;

        // 越界 face / 连接状态
        if (m.face < FACE_MIN || m.face > FACE_MAX) return Verdict.CANCEL;
        if (m.stateOrdinal < STATE_MIN || m.stateOrdinal > STATE_MAX) return Verdict.CANCEL;

        // 非法实体 ID
        if (m.hasEntityId && m.entityId < 0) return Verdict.CANCEL;

        // cursor 必须落在 0..1
        if (m.hasCursor && (outOfUnit(m.cursorX) || outOfUnit(m.cursorY) || outOfUnit(m.cursorZ)))
            return Verdict.CANCEL;

        // 负数或明显非法的长度/深度字段
        if (m.rawBytes < 0 || m.nbtDepth < 0 || m.maxStringLen < 0 || m.nbtBytes < 0)
            return Verdict.CANCEL;

        // 单包超大 payload → 熔断（不是 CANCEL，因为已具备 DoS 特征）
        if (m.rawBytes > cfg.firewall().maxRawBytes()) return Verdict.BREAKER;
        if (m.nbtDepth > cfg.firewall().maxNbtDepth()) return Verdict.BREAKER;
        if (m.maxStringLen > cfg.firewall().maxStringLen()) return Verdict.BREAKER;
        if (m.hasNbt && m.nbtBytes > cfg.firewall().maxRawBytes()) return Verdict.BREAKER;

        return Verdict.PASS;
    }

    private static boolean finite(double v) { return !Double.isNaN(v) && !Double.isInfinite(v); }
    private static boolean finite(float v) { return !Float.isNaN(v) && !Float.isInfinite(v); }
    private static boolean outOfUnit(float v) { return !finite(v) || v < 0f || v > 1f; }
}
