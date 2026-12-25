package io.mcge.check;

import io.mcge.core.PlayerSession;
import io.mcge.core.Verdict;
import io.mcge.reputation.ReputationTier;

import java.util.ArrayList;
import java.util.List;

/**
 * L1/L2/L3 检测引擎：纯数学 + 每玩家状态，零外部依赖、可脱离 Bukkit 单测。
 *
 * 数据来自两路：
 *  - 网络线程适配层：位置/旋转/动画/挖掘/放置/能力/窗口包 → Observation
 *  - 主线程 Bukkit 事件：EntityDamageByEntityEvent 等 → Observation（真实服务端距离）
 *
 * 分级：SOFT = 告警 + 加档（不进踢计数）；HARD = 进处罚链（5 次踢 / 3 轮封）。
 * 信誉档：VERIFIED 对"贵 check"降采样；ESCALATED 全跑且阈值收紧（D015）。
 * 所有 checkId 必须是 BanReasonRenderer 受控展示名，否则不写进 ban reason。
 */
public final class CheckSuite {

    // ---- 阈值（首版保守值；实机按 /mcge status 与误报反馈调整）----
    private static final double MAX_ABS_COORD = 30_000_000.0;
    private static final double MAX_SPEED_PER_FRAME = 1.10;     // 原版疾跑约 0.28/帧
    private static final double BLINK_DIST = 8.0;
    private static final long BLINK_GAP_MS = 1000L;
    // D049：原版 20 帧/秒，但网络批量/TPS 抖动下实测可达 23；阈值必须高于正常抖动上限
    private static final int TIMER_SOFT = 30, TIMER_HARD = 42;
    private static final double REACH_SOFT = 3.25, REACH_HARD = 4.5;
    // D048：原版按住左键挖掘时每 tick 发一次挥手包(~20 CPS)，阈值必须高于该速率
    private static final int CPS_SOFT = 20, CPS_HARD = 28;
    private static final int CPS_PERFECT = 24;
    // D050：1.21.11 矛的合法攻击距离约 4.5 格（剑 3 格），旧阈值 3.25/4.5 会误判
    private static final double SPEAR_REACH_SOFT = 5.0, SPEAR_REACH_HARD = 6.0;
    private static final int KA_CPS_SOFT = 12, KA_CPS_HARD = 18;
    private static final int PLACE_HARD = 18;   // D052：跳搭正常可达 8/s，阈值抬到外挂级
    private static final int DIG_NUKER = 25;
    private static final long SOFT_GAP_MS = 4000L, HARD_GAP_MS = 1500L;
    /** LP admin 权限组：阈值收紧系数（与 ESCALATED 的 0.82 可叠加）。 */
    private static final double ADMIN_TIGHT = 0.85;
    /** 原版起跳竖直初速；服务端预测必须在起跳帧赋值，否则正常跳跃被误判为持续上升。 */
    private static final double JUMP_INITIAL_VY = 0.42;
    private static final int JUMP_GRACE_TICKS = 6;

    private final List<Finding> empty = new ArrayList<>(0);

    /** 唯一入口：更新状态并返回本次所有结论。 */
    public List<Finding> evaluate(PlayerSession s, Observation o) {
        if (o == null || s == null) return empty;
        CheckState st = s.checkState();
        long now = o.nowMs;
        boolean escalated = s.tier() == ReputationTier.ESCALATED;
        boolean verified = s.tier() == ReputationTier.VERIFIED;
        double tight = (escalated ? 0.82 : 1.0) * (s.isAdminTight() ? ADMIN_TIGHT : 1.0);
        // D047：ESCALATED 的 ×0.82 只用于服务端自证的 Reach 距离判定；
        // 所有速率/CPS/位移类判据一律不随加档收紧，彻底切断「误判→加档→更紧→更多误判」正反馈。
        double moveTight = s.isAdminTight() ? ADMIN_TIGHT : 1.0;
        // D049：速度药水/属性修饰的合法加速倍率，由主线程同步；只放宽位移类判据
        double scale = Math.max(1.0, s.movementScale());
        boolean verticalExempt = s.isVerticalExempt();
        // D050：1.21.11 矛 Jab(含 Lunge 突进附魔) / Charge 蓄力。
        // Lunge 给 0.458×等级 格/tick 水平冲量(最高 27.48 格/秒)、空中更远，
        // 且 charge 长按会触发 NoSlow 类误报。动作后 1.5s 内暂停位移/垂直类判据。
        boolean spear = s.spearActive(now);
        // D051：鞘翅滑翔 / 烟花火箭推进是 1.11.1 起的合法高速飞行，
        // 烟花推进期间水平与垂直速度都远超常规阈值，位移/垂直类判据整体暂停。
        // 退出滑翔后保留 2s 惯性宽限；Reach/KillAura/AC/穿墙/L0 不豁免。
        // D052：顶头跑跳（dy 被头顶方块截断）与风弹冲量同属合法垂直/水平异常，
        // 与长矛突进、鞘翅滑翔合并进同一位移豁免；Reach 仍只按 spear 放宽。
        boolean motionExempt = spear || s.glideActive(now)
                || s.isHeadBlocked() || s.impulseActive(now);
        List<Finding> out = new ArrayList<>(3);
        double motion = Math.abs(o.dx) + Math.abs(o.dy) + Math.abs(o.dz);

        // 0. 传送 / 会话重置：不产生任何判决，并解除冻结豁免
        if (o.kind == Observation.Kind.TELEPORT) { st.reset(); s.frozenExempt(false); return empty; }

        // 0.1 D046：登录插件「未登录冻结」识别 + 入服宽限
        // 登录类插件常把未登录玩家 setFlying/循环拉回原位，表现为「从未移动却一直在空中静止」，
        // 旧版据此判 Fly 悬浮/上升 → SOFT/HARD 加档 → 阈值收紧 → 更多 HARD → 5 次踢 / 3 轮封。
        if (now < s.detectResumeAtMs()) return empty;
        // D047 活跃闸门：近期没有任何主动输入（挂机静止 / 登录插件冻结 / 心跳批量到达）→ 零结论。
        // 只有 POSITION 有位移、挥手、攻击、挖掘、放置、窗口点击才开门；
        // CLIENT_TICK_END / KEEP_ALIVE / PLAYER_INPUT / PLAYER_LOADED 等引擎自动包永不开门。
        // 当前包本身若是主动输入，先开门再判定（单包检测路径也可正常判罚）
        if (isPlayerInput(o, motion)) st.lastInputMs = now;
        final boolean active = st.lastInputMs != Long.MIN_VALUE
                && now - st.lastInputMs <= s.cfg().detect().recentMotionMs();
        // D047：闸门只过滤「结论输出」，状态照常维护。
        // 否则长静默后的首个位置包不会更新 lastPosMs，Blink 等跨帧判据会失效。
        s.frozenExempt(!active);

        // 1. 协议层不变量（CANCEL 由适配层直接丢包）
        if (!finite(o.x) || !finite(o.y) || !finite(o.z) || !finite(o.yaw) || !finite(o.pitch)
                || Math.abs(o.x) > MAX_ABS_COORD || Math.abs(o.y) > MAX_ABS_COORD
                || Math.abs(o.z) > MAX_ABS_COORD || Math.abs(o.pitch) > 90.0f) {
            add(out, st, now, "Fly", Verdict.CANCEL, "非法坐标或朝向", HARD_GAP_MS);
            return out;
        }

        // 2. 位置帧
        if (o.kind == Observation.Kind.POSITION) {
            double horiz = Math.hypot(o.dx, o.dz);
            if (motion > 0.01) {
                st.lastMotionMs = now;
                st.frozenTicks = 0;
            } else st.frozenTicks++;
            boolean wasMoving = st.lastMotionMs != Long.MIN_VALUE
                    && now - st.lastMotionMs < s.cfg().detect().recentMotionMs();
            st.posFrames.add(now);
            boolean longGap = st.lastPosMs != Long.MIN_VALUE && now - st.lastPosMs > BLINK_GAP_MS;

            // Timer：位置帧与 tick 心跳双窗口取 max（D042，1.21.11 CLIENT_TICK_END）
            if (!motionExempt) timer(out, st, now, moveTight, st.posFrames.within(now, 1000));

            // Blink：长时间静默后大位移
            if (!motionExempt && longGap && horiz > BLINK_DIST) {
                add(out, st, now, "Blink", Verdict.HARD, "静默后位移=" + fmt(horiz), HARD_GAP_MS);
            }

            // Speed：单帧水平位移
            if (!motionExempt && horiz > MAX_SPEED_PER_FRAME * moveTight * scale) {
                st.steadyAirTicks++;
                if (st.steadyAirTicks >= 3) add(out, st, now, "Speed", Verdict.HARD, "单帧=" + fmt(horiz), HARD_GAP_MS);
                else add(out, st, now, "Speed", Verdict.SOFT, "单帧=" + fmt(horiz), SOFT_GAP_MS);
            } else st.steadyAirTicks = 0;

            // 运动学（离散 tick 模型，不用 recvNs 作 dt，D003）
            double g = 0.08, drag = 0.98;
            if (o.onGround) {
                st.groundTicks++;
                // D049：NoFall 的特征是「落差大但空中帧数异常少」＝客户端提前声称落地。
                // 旧判据 airTicks>6 && 落差>3 恰好在抓正常长摔落（截图「落差=6.00」误报根源）。
                if (!motionExempt && !verticalExempt && st.airTicks >= 2 && st.airTicks <= 6
                        && st.fallStartY > 0 && st.fallStartY - o.y > 4.0) {
                    add(out, st, now, "NoFall", Verdict.SOFT, "落差=" + fmt(st.fallStartY - o.y)
                            + " 空中帧=" + st.airTicks, SOFT_GAP_MS);
                }
                st.airTicks = 0; st.ascendTicks = 0; st.predictedVy = 0;
                st.fallStartY = o.y;
                // D053：落地重置空中脉冲与重力累计
                st.airUpPulses = 0; st.inAirUpPulse = false; st.predictedFall = 0;
            } else {
                boolean justLeftGround = st.groundTicks > 0;
                st.groundTicks = 0;
                st.airTicks++;
                if (st.jumpGraceTicks > 0) st.jumpGraceTicks--;
                // 起跳帧：赋原版初速，否则预测「一直下落」会把正常跳跃的上升段全判成异常上升
                if (justLeftGround && o.dy > 0) {
                    st.predictedVy = JUMP_INITIAL_VY;
                    st.jumpGraceTicks = JUMP_GRACE_TICKS;
                }
                st.predictedVy = (st.predictedVy - g) * drag;
                // ---- D053：服务端自证的两条新判据 ----
                // (A) 重力累计：predictedVy 转负后，服务端每帧预期下降量累加；
                //     合法自由落体的实际 dy 与该模型(vanilla g=0.08, drag=0.98)贴合，差值≈0；
                //     Fly 悬浮/水平飞行/带上下 bob 的挂会让实际下降远小于预期 → 差值持续扩大。
                //     不依赖 dy 连续静止，因此补上 D048/D049 收紧后「边飞边微浮动」的检测空洞。
                st.predictedFall += Math.max(0.0, -st.predictedVy);
                double gravityGap = st.fallStartY > 0
                        ? st.predictedFall - (st.fallStartY - o.y) : 0.0;
                // (B) 空中再加速脉冲：服务端认为该下落(predictedVy<-0.1)，客户端却明显上升。
                //     合法起跳的上升段 predictedVy 为正且被 jumpGrace 覆盖，永不计数；
                //     AirJump / 空中连跳 / 间歇式 Fly 每次「空中再跳」记一个脉冲。
                boolean reaccel = st.jumpGraceTicks == 0 && st.predictedVy < -0.1 && o.dy > 0.05;
                if (reaccel) {
                    if (!st.inAirUpPulse) { st.inAirUpPulse = true; st.airUpPulses++; }
                } else st.inAirUpPulse = false;

                if (!motionExempt && !verticalExempt && wasMoving && st.jumpGraceTicks == 0) {
                    if (st.airUpPulses >= 2) {
                        add(out, st, now, "Fly", Verdict.HARD,
                                "空中连跳 脉冲=" + st.airUpPulses + " 空中帧=" + st.airTicks, HARD_GAP_MS);
                    } else if (st.airTicks > 10 && gravityGap > 2.5) {
                        add(out, st, now, "Fly", Verdict.HARD,
                                "反重力偏离=" + fmt(gravityGap) + " 滞空=" + st.airTicks + " 帧", HARD_GAP_MS);
                    } else if (st.airUpPulses == 1 && gravityGap > 1.2) {
                        add(out, st, now, "Fly", Verdict.SOFT,
                                "疑似空中再加速", SOFT_GAP_MS);
                    }
                }
                // Fly：连续垂直静止超过 12 帧（原版跳跃上升段约 6 帧，且有起跳宽限）
                if (Math.abs(o.dy) < 0.004) st.stillAirTicks++;
                else st.stillAirTicks = 0;
                // D048：只有「服务端预测应下落、客户端却报告垂直静止」才是反重力悬浮。
                // 摔落/落地/边缘碰撞时 predictedVy 会被清零或客户端报 onGround，不再误判 Fly。
                if (!motionExempt && !verticalExempt && wasMoving && st.jumpGraceTicks == 0 && st.predictedVy < -0.25
                        && st.stillAirTicks > (int) (12 * moveTight)) {
                    add(out, st, now, "Fly", Verdict.HARD, "空中悬浮 " + st.stillAirTicks + " 帧", HARD_GAP_MS);
                }
                // Fly：持续上升（收紧后对 admin 组更严；原版跳跃上升段够不着 10 帧）
                if (o.dy > 0 && Math.abs(o.dy - st.predictedVy) > 0.45) st.ascendTicks++;
                else st.ascendTicks = 0;
                // D049：上升异常必须是「服务端预测应下落、客户端却在上升」。
                // 正常跳跃/药水/弹跳的上升段 predictedVy 为正或处于起跳宽限，不再误判。
                if (!motionExempt && !verticalExempt && wasMoving && st.jumpGraceTicks == 0 && st.predictedVy < -0.25
                        && st.ascendTicks > (int) (10 * moveTight)) {
                    add(out, st, now, "Fly", Verdict.HARD, "持续上升 " + st.ascendTicks + " 帧", HARD_GAP_MS);
                }
                if (o.dy < 0 && st.fallStartY == 0) st.fallStartY = o.y;
            }

            // Jesus：贴液面匀速（弱判据，只 SOFT）
            if (!motionExempt && o.onGround && Math.abs(o.dy) < 0.001 && horiz > 0.4 && st.groundTicks > 20) {
                double frac = o.y - Math.floor(o.y);
                if (frac > 0.45 && frac < 0.65) {
                    add(out, st, now, "Jesus", Verdict.SOFT, "液面匀速", SOFT_GAP_MS);
                }
            }

            // NoSlow：使用物品/潜行中仍高速（由 ENTITY_ACTION 置 intValue 标记）
            if (st.lastAnyMs != Long.MIN_VALUE && now - st.lastAnyMs < 200
                    && !motionExempt && horiz > 0.55 * moveTight * scale) {
                add(out, st, now, "NoSlow", Verdict.SOFT, "状态中位移=" + fmt(horiz), SOFT_GAP_MS);
            }

            st.lastPosMs = now;
            st.lastX = o.x; st.lastY = o.y; st.lastZ = o.z;
            st.hasLast = true;
        }

        // 3. 旋转帧（KillAura 转头分布）
        if (o.kind == Observation.Kind.ROTATION || (o.kind == Observation.Kind.POSITION && o.hasRot)) {
            st.rotations.add(now);
            float dyaw = Math.abs(o.yaw - st.lastYaw);
            if (dyaw > 180) dyaw = 360 - dyaw;
            int rotRate = st.rotations.within(now, 1000);
            if (dyaw > 60 && rotRate > 12 && st.attacks.within(now, 1000) >= 3) {
                add(out, st, now, "KillAura", Verdict.SOFT, "瞬时转头=" + (int) dyaw, SOFT_GAP_MS);
            }
            st.lastYaw = o.yaw; st.lastPitch = o.pitch; st.lastRotMs = now;
        }

        // 4. 主线程攻击（真实服务端距离）
        if (o.kind == Observation.Kind.ATTACK) {
            st.attacks.add(now);
            s.combat().noteCombat(now);
            int cps = st.attacks.within(now, 1000);
            // targetDist < 0 = 网络层观测（无服务端距离），只跑 KillAura 判据
            if (o.targetDist >= 0) {
                // 穿墙攻击：服务端独立视线判定被方块阻挡，且不是贴身（贴身仍可能合法）
                if (o.blocked && o.targetDist > 1.5) {
                    add(out, st, now, "Reach", Verdict.HARD,
                            "穿墙攻击 距离=" + fmt(o.targetDist) + " 视线被阻挡", HARD_GAP_MS);
                }
                double rSoft = spear ? SPEAR_REACH_SOFT : REACH_SOFT * tight;
                double rHard = spear ? SPEAR_REACH_HARD : REACH_HARD * tight;
                if (o.targetDist > rHard) {
                    add(out, st, now, "Reach", Verdict.HARD, "距离=" + fmt(o.targetDist), HARD_GAP_MS);
                } else if (o.targetDist > rSoft) {
                    add(out, st, now, "Reach", Verdict.SOFT, "距离=" + fmt(o.targetDist), SOFT_GAP_MS);
                }
            }
            if (cps > KA_CPS_HARD * moveTight) add(out, st, now, "KillAura", Verdict.HARD, "CPS=" + cps, HARD_GAP_MS);
            else if (cps > KA_CPS_SOFT * moveTight) add(out, st, now, "KillAura", Verdict.SOFT, "CPS=" + cps, SOFT_GAP_MS);
            if (st.lastTargetId != Integer.MIN_VALUE && st.lastTargetId != o.intValue) {
                st.targetSwitches++;
                st.lastTargetSwitchMs = now;
                if (st.targetSwitches >= 4 && st.attacks.within(now, 2000) >= 6) {
                    add(out, st, now, "KillAura", Verdict.SOFT, "多目标切换=" + st.targetSwitches, SOFT_GAP_MS);
                    st.targetSwitches = 0;
                }
            }
            if (st.lastAttackMs != Long.MIN_VALUE && now - st.lastAttackMs > 3000) st.attackWithoutSwing = 0;
            st.lastTargetId = o.intValue;
            st.lastAttackMs = now;
            st.lastAttackYaw = o.yaw;
        }

        // 5. 挥手 / 点击（AutoClicker）
        if (o.kind == Observation.Kind.SWING || o.kind == Observation.Kind.CLICK) {
            // D048：1.21.x 原版按住左键挖掘方块时客户端每 tick 发送 ANIMATION(挥手)，
            // 速率恰好约 20 CPS；这不是连点器点击。挖掘上下文内的挥手不进 AC 统计窗口。
            boolean miningSwing = o.kind == Observation.Kind.SWING
                    && st.lastDigMs != Long.MIN_VALUE && now - st.lastDigMs < 1000;
            // D050：矛 Jab 的标准挥手动画同样由 tick 驱动，不是连点器点击
            boolean spearSwing = spear && o.kind == Observation.Kind.SWING;
            if (!miningSwing && !spearSwing) {
                st.swings.add(now);
                st.clicks.add(now);
            }
            int cps = st.swings.within(now, 1000);
            if (cps > CPS_HARD * moveTight) add(out, st, now, "AC", Verdict.HARD, "CPS=" + cps, HARD_GAP_MS);
            else if (cps > CPS_SOFT * moveTight) add(out, st, now, "AC", Verdict.SOFT, "CPS=" + cps, SOFT_GAP_MS);
            // 联合判据：高 CPS + 间隔方差极小（单一方差不判挂，GLOSSARY）
            // D047：原版挥手由 tick 驱动，间隔本就极规律（方差小是 vanilla 特征），
            // 故「完美间隔」必须与接近自动点击器级别的 CPS 联合，低 CPS 永不触发。
            if (cps > CPS_PERFECT * moveTight) {
                double var = intervalVariance(st.clicks.last(20));
                if (var < 2.0 && st.clicks.size() >= 16) {
                    add(out, st, now, "AC", Verdict.HARD, "间隔方差=" + fmt(var), HARD_GAP_MS);
                }
            }
            if (o.kind == Observation.Kind.SWING) st.attackWithoutSwing = 0;
        }

        // 6. 挖掘（FastBreak / Nuker）
        if (o.kind == Observation.Kind.DIG_START) {
            st.lastDigMs = now;
            st.digStartMs = now; st.lastDigSeq = o.intValue; st.digs.add(now);
            if (st.digs.within(now, 1000) > DIG_NUKER) {
                add(out, st, now, "FastBreak", Verdict.HARD, "挖掘频率=" + st.digs.within(now, 1000), HARD_GAP_MS);
            }
        } else if (o.kind == Observation.Kind.DIG_FINISH) {
            st.lastDigMs = now;
            // 穿墙破坏：服务端视线被阻挡
            // D052：blocked 由主线程 blockOccluded 严格判定（贴身/相邻方块/边缘命中已排除）
            if (o.blocked) {
                add(out, st, now, "FastBreak", Verdict.SOFT, "穿墙破坏（隔墙射线命中）", SOFT_GAP_MS);
            }
            // 主线程 BlockBreakEvent 也会送 DIG_FINISH：按真实破坏频率判 Nuker
            st.digs.add(now);
            int dr = st.digs.within(now, 1000);
            if (dr > DIG_NUKER) {
                add(out, st, now, "FastBreak", Verdict.HARD, "破坏/s=" + dr, HARD_GAP_MS);
            }
            // D043：禁用「START→FINISH 包间隔」判据。1.21.11 客户端瞬间破坏会让两包落在
            // 同一毫秒批次，d≈0~1ms，正常挖几个方块必中 HARD；服务端本就拿不到真实挖掘耗时。
            // FastBreak 只保留服务端自证的 Nuker 频率与穿墙视线判定。
            st.digStartMs = Long.MIN_VALUE;
        } else if (o.kind == Observation.Kind.DIG_CANCEL) {
            st.lastDigMs = now;
            st.digStartMs = Long.MIN_VALUE;
        }

        // 7. 放置（Scaffold）
        if (o.kind == Observation.Kind.PLACE) {
            st.places.add(now);
            // 穿墙放置：服务端视线被阻挡
            if (o.blocked) {
                add(out, st, now, "Scaffold", Verdict.SOFT, "穿墙放置（隔墙射线命中）", SOFT_GAP_MS);
            }
            int rate = st.places.within(now, 1000);
            if (rate > PLACE_HARD) add(out, st, now, "Scaffold", Verdict.HARD, "放置/s=" + rate, HARD_GAP_MS);
            // D052：原「空中放置/s > 8」正好抓正常跳搭/搭路（原版速搭常规技巧），已删除。
            // Scaffold 只保留接近外挂级别的极端放置速率与服务端自证的穿墙视线判定。
            st.lastPlaceMs = now;
            st.lastPlaceX = o.x; st.lastPlaceY = o.y; st.lastPlaceZ = o.z;
        }

        // 8. 能力包：客户端自报飞行
        if (o.kind == Observation.Kind.ABILITIES && o.intValue == 1) {
            add(out, st, now, "Fly", Verdict.SOFT, "客户端上报 abilities.flying", SOFT_GAP_MS);
        }

        // 9. 实体动作：潜行/疾跑/使用物品状态标记（供 NoSlow）
        if (o.kind == Observation.Kind.ENTITY_ACTION) st.lastAnyMs = now;

        // 10. 窗口点击：箱子秒偷
        if (o.kind == Observation.Kind.WINDOW_CLICK) {
            st.windows.add(now);
            if (st.windows.within(now, 1000) > 30) {
                add(out, st, now, "AC", Verdict.SOFT, "窗口点击/s=" + st.windows.within(now, 1000), SOFT_GAP_MS);
            }
        }

        // 11. 1.21.11 客户端 tick 心跳：独立窗口判 Timer，不受位置包伪装影响
        if (o.kind == Observation.Kind.TICK_END) {
            // D047：心跳只作时间基准观测，绝不单独触发 Timer。
            // 1.21.11 CLIENT_TICK_END 到达速率受网络批量/登录插件影响，静止时可达 30+/s，
            // 旧版据此判 Timer → 加档 → 阈值更紧 → 一堆 HARD → 封禁。
            st.tickFrames.add(now);
        }

        // 12. VERIFIED 降采样：只保留 HARD 与 CANCEL，丢弃本轮 SOFT（贵 check 的统计结论）
        if (verified && !escalated && out.size() > 0) {
            out.removeIf(f -> f.verdict == Verdict.SOFT);
        }
        if (!active) out.removeIf(f -> f.verdict != Verdict.CANCEL);
        return out;
    }

    /** D047：只有玩家主动操作才打开活跃闸门；引擎自动包（心跳/keepalive/input/loaded）永不开门。 */
    private static boolean isPlayerInput(Observation o, double motion) {
        switch (o.kind) {
            case POSITION:      return motion > 0.01;
            case SWING: case CLICK: case ATTACK:
            case DIG_START: case DIG_FINISH: case DIG_CANCEL:
            case PLACE: case WINDOW_CLICK:
                return true;
            default:            return false;
        }
    }

    private static void timer(List<Finding> out, CheckState st, long now, double tight, int rate) {
        if (rate > TIMER_HARD * tight) add(out, st, now, "Timer", Verdict.HARD, "帧/s=" + rate, HARD_GAP_MS);
        else if (rate > TIMER_SOFT * tight) add(out, st, now, "Timer", Verdict.SOFT, "帧/s=" + rate, SOFT_GAP_MS);
    }

    private static void add(List<Finding> out, CheckState st, long now,
                            String id, Verdict v, String detail, long gap) {
        // SOFT 与 HARD 分开记账：否则一条 SOFT 会挡住接下来 1.5s 内的升级 HARD
        if (!st.allow(id + "|" + v.name(), now, gap)) return;
        out.add(new Finding(id, v, detail));
    }

    private static double intervalVariance(long[] ts) {
        if (ts.length < 4) return Double.MAX_VALUE;
        // 取排序后的相邻间隔（窗口本身按时间递增）
        double mean = 0; int n = 0;
        double[] gaps = new double[ts.length - 1];
        for (int i = 1; i < ts.length; i++) {
            long d = ts[i] - ts[i - 1];
            if (d <= 0 || d > 5000) continue;
            gaps[n] = d; mean += d; n++;
        }
        if (n < 3) return Double.MAX_VALUE;
        mean /= n;
        double v = 0;
        for (int i = 0; i < n; i++) v += (gaps[i] - mean) * (gaps[i] - mean);
        return v / n;
    }

    private static boolean finite(double v) { return !Double.isNaN(v) && !Double.isInfinite(v); }
    private static boolean finite(float v) { return !Float.isNaN(v) && !Float.isInfinite(v); }
    private static String fmt(double v) { return String.format("%.2f", v); }
}
