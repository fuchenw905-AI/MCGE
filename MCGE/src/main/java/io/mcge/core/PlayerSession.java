package io.mcge.core;

import io.mcge.check.CheckState;
import io.mcge.config.McgeConfig;
import io.mcge.firewall.NbtSanity;
import io.mcge.firewall.PpsBudget;
import io.mcge.reputation.ReputationTier;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.UUID;

/** 每玩家状态容器。信誉档变化时帧历史容量自动跟随（20/40/120）。 */
public final class PlayerSession {
    private final UUID uuid;
    private final String sessionId;
    private final McgeConfig cfg;

    private ReputationTier tier = ReputationTier.STANDARD;
    private int frameCapacity;
    private final Deque<Frame> frames = new ArrayDeque<>();
    private final CombatWindow combat = new CombatWindow();
    private final BreakerState breaker = new BreakerState();
    private final ViolationView vl = new ViolationView();
    private final NbtSanity.Budget nbtBudget = new NbtSanity.Budget();
    private final PpsBudget ppsBudget = new PpsBudget();
    /** L1/L2/L3 检测状态（纯内存，纯数学）。 */
    private final CheckState checkState = new CheckState();

    /** 真 OP（服主）完全免检：跳过 L1/L2/L3、处罚链、信誉挑战与 /report 加档；L0 防火墙仍保留。 */
    private volatile boolean exempt;
    /** LP admin 权限组：阈值收紧 + SOFT 结论写独立审计日志（不免检）。 */
    private volatile boolean adminTight;
    /** D046：入服宽限截止（毫秒时间戳），由适配层首帧设置。 */
    private volatile long detectResumeAtMs;
    /** D046：连续静止被判定为「登录插件冻结」，暂停检测直到出现有效位移。 */
    private volatile boolean frozenExempt;
    /** D049：主线程同步的移动速度倍率（速度药水/属性修饰），网络线程只读。 */
    private volatile double movementScale = 1.0;
    /** D049：创造/旁观/允许飞行/缓降/漂浮/鞘翅等合法垂直运动，跳过 Fly/NoFall 判据。 */
    private volatile boolean verticalExempt;
    /** D050：主线程同步「手持矛」（1.21.11）；网络线程只读。 */
    private volatile boolean spearHeld;
    /** D050：最近一次矛动作(Jab/Charge/Lunge)的豁免窗口截止，覆盖突进冲量与后续速度惯性。 */
    private volatile long spearActionUntilMs;
    /** D051：主线程同步的鞘翅滑翔状态（LivingEntity#isGliding）。 */
    private volatile boolean gliding;
    /** D051：退出滑翔后的惯性宽限截止，覆盖烟花余速与落地前的高速帧。 */
    private volatile long glideUntilMs;
    /** D052：主线程同步「头顶有实心方块」，顶头跑跳时 dy 被截断不再判 Fly/NoFall。 */
    private volatile boolean headBlocked;
    /** D052：风弹等合法瞬时冲量的豁免截止。 */
    private volatile long impulseUntilMs;

    public PlayerSession(McgeConfig cfg, UUID uuid, String sessionId) {
        this.cfg = cfg;
        this.uuid = uuid;
        this.sessionId = sessionId;
        resize(cfg.profile(tier).frames());
    }

    public UUID uuid() { return uuid; }
    public String sessionId() { return sessionId; }
    public ReputationTier tier() { return tier; }
    public Deque<Frame> frames() { return frames; }
    public int frameCapacity() { return frameCapacity; }
    public CombatWindow combat() { return combat; }
    public BreakerState breaker() { return breaker; }
    public ViolationView vl() { return vl; }
    /** B3 L0：每秒累计 NBT 字节预算。 */
    public NbtSanity.Budget nbtBudget() { return nbtBudget; }
    /** B3 L0：1 秒滑窗 PPS 计数。 */
    public PpsBudget ppsBudget() { return ppsBudget; }
    public McgeConfig cfg() { return cfg; }
    public CheckState checkState() { return checkState; }

    public boolean isExempt() { return exempt; }
    public void exempt(boolean v) { this.exempt = v; }
    public boolean isAdminTight() { return adminTight; }
    public void adminTight(boolean v) { this.adminTight = v; }

    public long detectResumeAtMs() { return detectResumeAtMs; }
    public void pauseUntil(long t) { this.detectResumeAtMs = t; }
    public double movementScale() { return movementScale; }
    public void movementScale(double v) { this.movementScale = v; }
    public boolean isSpearHeld() { return spearHeld; }
    public void spearHeld(boolean v) { this.spearHeld = v; }
    public boolean spearActive(long now) { return spearActionUntilMs > now; }
    public void noteSpearAction(long now) { this.spearActionUntilMs = now + 1500L; }
    public boolean glideActive(long now) { return gliding || now < glideUntilMs; }
    public void setGliding(boolean v, long now) {
        this.gliding = v;
        if (!v) this.glideUntilMs = now + 2000L;
    }
    public boolean isHeadBlocked() { return headBlocked; }
    public void headBlocked(boolean v) { this.headBlocked = v; }
    public boolean impulseActive(long now) { return now < impulseUntilMs; }
    public void noteImpulse(long now) { this.impulseUntilMs = now + 1500L; }
    public boolean isVerticalExempt() { return verticalExempt; }
    public void verticalExempt(boolean v) { this.verticalExempt = v; }
    public boolean isFrozenExempt() { return frozenExempt; }
    public void frozenExempt(boolean v) { this.frozenExempt = v; }

    /** 改档即撤销/启用降采样：帧容量随档位变化，多余旧帧从头部丢弃。 */
    public void tier(ReputationTier t) {
        this.tier = t;
        resize(cfg.profile(t).frames());
    }

    public void offer(Frame f) {
        while (frames.size() >= frameCapacity) frames.pollFirst();
        frames.addLast(f);
    }

    private void resize(int cap) {
        this.frameCapacity = cap;
        while (frames.size() > cap) frames.pollFirst();
    }
}
