package io.mcge.check;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * 每个玩家的检测状态（纯内存、零外部依赖）。
 * 所有时间以 nowMs 注入，便于单测控时；滑窗查询即衰减，不需要全局 tick。
 */
public final class CheckState {

    /** 定长时间戳滑窗，用于 CPS / Timer / 放置速率 / 点击间隔。 */
    public static final class Window {
        private final Deque<Long> q = new ArrayDeque<>();
        public void add(long t) { q.addLast(t); }
        public int within(long now, long ms) {
            while (!q.isEmpty() && now - q.peekFirst() > ms) q.pollFirst();
            return q.size();
        }
        public void clear() { q.clear(); }
        public long[] last(int n) {
            int k = Math.min(n, q.size());
            long[] out = new long[k];
            int i = 0;
            for (long v : q) { if (i >= k) break; out[i++] = v; }
            return out;
        }
        public int size() { return q.size(); }
    }

    // 上一帧观测（网络层维护，服务端可信的"观测值"）
    public boolean hasLast;
    public double lastX, lastY, lastZ;
    public float lastYaw, lastPitch;
    public long lastPosMs = Long.MIN_VALUE;
    public long lastRotMs = Long.MIN_VALUE;
    public long lastAnyMs = Long.MIN_VALUE;

    // 运动学
    public int airTicks;
    public int groundTicks;
    public double predictedVy;
    public double fallStartY;
    public int ascendTicks;
    public int steadyAirTicks;
    public int jumpGraceTicks;   // 起跳后宽限帧，宽限内不判 Fly
    public int stillAirTicks;    // 连续垂直静止帧数
    public long lastMotionMs = Long.MIN_VALUE;  // 最近一次有效位移（区分 Fly 悬浮与登录插件冻结）
    public long lastInputMs = Long.MIN_VALUE;   // D047 最近一次玩家主动输入（活跃闸门）
    public long lastDigMs = Long.MIN_VALUE;     // D048 最近一次挖掘包（挥手豁免上下文）
    public int frozenTicks;      // 连续完全静止帧数
    // D053：空中再加速脉冲（AirJump / 空中连跳）与重力累计偏离（抓带 bob 的 Fly）
    public int airUpPulses;
    public boolean inAirUpPulse;
    public double predictedFall;

    // 各动作滑窗
    public final Window posFrames = new Window();     // Timer / Blink
    public final Window tickFrames = new Window();    // 1.21.11 CLIENT_TICK_END 心跳（D042）
    public final Window attacks = new Window();       // KillAura CPS
    public final Window swings = new Window();        // AC
    public final Window clicks = new Window();        // AC 间隔分布
    public final Window places = new Window();        // Scaffold
    public final Window digs = new Window();          // FastBreak
    public final Window windows = new Window();       // ChestStealer（并入 AC 展示名）
    public final Window rotations = new Window();     // KillAura 转头

    // 战斗
    public int lastTargetId = Integer.MIN_VALUE;
    public int targetSwitches;
    public long lastTargetSwitchMs;
    public double lastAttackYaw;
    public long lastAttackMs = Long.MIN_VALUE;
    public int attackWithoutSwing;

    // 挖掘 / 放置
    public long digStartMs = Long.MIN_VALUE;
    public int lastDigSeq = -1;
    public long lastPlaceMs = Long.MIN_VALUE;
    public double lastPlaceX, lastPlaceY, lastPlaceZ;

    // 抑制：同 check 连续刷屏（SOFT 每 4s、HARD 每 1.5s 各一次）
    public final java.util.Map<String, Long> lastReport = new java.util.concurrent.ConcurrentHashMap<>();

    /** 协议级包序守卫：按包型独立（D042，避免跨包型 sequence 互相污染）。 */
    public final PacketOrderGuard digOrder = new PacketOrderGuard();
    public final PacketOrderGuard placeOrder = new PacketOrderGuard();

    /** 是否允许该 check 在此刻再次上报；通过则登记时间。 */
    public boolean allow(String checkId, long now, long gapMs) {
        Long last = lastReport.get(checkId);
        if (last != null && now - last < gapMs) return false;
        lastReport.put(checkId, now);
        return true;
    }

    public void reset() {
        hasLast = false; airTicks = 0; groundTicks = 0; predictedVy = 0;
        ascendTicks = 0; steadyAirTicks = 0; targetSwitches = 0;
        jumpGraceTicks = 0; stillAirTicks = 0;
        lastMotionMs = Long.MIN_VALUE; frozenTicks = 0; lastInputMs = Long.MIN_VALUE;
        airUpPulses = 0; inAirUpPulse = false; predictedFall = 0;
        lastDigMs = Long.MIN_VALUE;
        posFrames.clear(); tickFrames.clear(); attacks.clear(); swings.clear(); clicks.clear();
        places.clear(); digs.clear(); windows.clear(); rotations.clear();
        lastReport.clear(); digOrder.reset(); placeOrder.reset();
        lastPosMs = Long.MIN_VALUE; lastRotMs = Long.MIN_VALUE;
        lastAnyMs = Long.MIN_VALUE; lastAttackMs = Long.MIN_VALUE;
        digStartMs = Long.MIN_VALUE; lastDigSeq = -1;
        lastTargetId = Integer.MIN_VALUE; attackWithoutSwing = 0;
        fallStartY = 0; lastPlaceMs = Long.MIN_VALUE;
    }
}
