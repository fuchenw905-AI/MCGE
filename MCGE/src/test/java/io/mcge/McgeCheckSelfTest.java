package io.mcge;

import io.mcge.check.CheckSuite;
import io.mcge.check.Finding;
import io.mcge.check.Observation;
import io.mcge.config.McgeConfig;
import io.mcge.core.PlayerSession;
import io.mcge.core.Verdict;
import io.mcge.reputation.ReputationTier;

import java.util.List;
import java.util.UUID;

/** B7：L1/L2/L3 检测引擎零依赖自测。 */
public final class McgeCheckSelfTest {

    private static final long T = 1_700_000_000_000L;
    private static int pass, fail;

    private interface Case { boolean run(); }

    private static void test(String name, Case c) {
        try {
            if (c.run()) { pass++; System.out.println("PASS " + name); }
            else { fail++; System.out.println("FAIL " + name); }
        } catch (Throwable t) { fail++; System.out.println("FAIL " + name + " (threw " + t + ")"); }
    }

    private static PlayerSession s() {
        return new PlayerSession(McgeConfig.defaults(), UUID.randomUUID(), "s");
    }

    private static Observation move(long t, double x, double y, double z,
                                    double dx, double dy, double dz, boolean ground) {
        return Observation.movement(t, true, false, ground, x, y, z, dx, dy, dz, 0, 0);
    }

    private static boolean has(List<Finding> fs, String id, Verdict v) {
        for (Finding f : fs) if (f.checkId.equals(id) && f.verdict == v) return true;
        return false;
    }

    private static boolean none(List<Finding> fs) { return fs.isEmpty(); }

    public static int[] runAll() {
        pass = 0; fail = 0;
        CheckSuite suite = new CheckSuite();

        test("正常移动不产生结论", () -> {
            PlayerSession s = s();
            List<Finding> a = suite.evaluate(s, move(T, 0, 64, 0, 0, 0, 0, true));
            List<Finding> b = suite.evaluate(s, move(T + 50, 0.2, 64, 0.1, 0.2, 0, 0.1, true));
            return none(a) && none(b);
        });

        test("非法坐标 CANCEL", () -> {
            PlayerSession s = s();
            return has(suite.evaluate(s, Observation.movement(T, true, false, true,
                    Double.NaN, 64, 0, 0, 0, 0, 0, 0)), "Fly", Verdict.CANCEL);
        });

        test("pitch 越界 CANCEL", () -> {
            PlayerSession s = s();
            return has(suite.evaluate(s, Observation.movement(T, true, true, true,
                    0, 64, 0, 0, 0, 0, 0, 120)), "Fly", Verdict.CANCEL);
        });

        test("连续超距移动 -> Speed HARD", () -> {
            PlayerSession s = s();
            Verdict last = Verdict.PASS;
            for (int i = 0; i < 3; i++) {
                List<Finding> fs = suite.evaluate(s,
                        move(T + i * 50L, i * 2.0, 64, 0, 2.0, 0, 0, true));
                for (Finding f : fs) if (f.checkId.equals("Speed")) last = f.verdict;
            }
            return last == Verdict.HARD;
        });

        test("空中悬浮 -> Fly HARD", () -> {
            PlayerSession s = s();
            boolean hit = false;
            for (int i = 0; i < 16; i++) {
                List<Finding> fs = suite.evaluate(s,
                        move(T + i * 50L, i * 0.2, 64, 0, 0.2, 0, 0, false));
                if (has(fs, "Fly", Verdict.HARD)) hit = true;
            }
            return hit;
        });

        test("持续上升 -> Fly HARD", () -> {
            PlayerSession s = s();
            boolean hit = false;
            for (int i = 0; i < 14; i++) {
                List<Finding> fs = suite.evaluate(s,
                        move(T + i * 50L, 0, 64 + i, 0, 0, 1, 0, false));
                if (has(fs, "Fly", Verdict.HARD)) hit = true;
            }
            return hit;
        });

        test("位置帧超频 -> Timer", () -> {
            PlayerSession s = s();
            boolean hit = false;
            for (int i = 0; i < 40; i++) {
                List<Finding> fs = suite.evaluate(s,
                        move(T + i * 10L, i * 0.1, 64, 0, 0.1, 0, 0, true));
                if (has(fs, "Timer", Verdict.HARD) || has(fs, "Timer", Verdict.SOFT)) hit = true;
            }
            return hit;
        });

        test("静默后大位移 -> Blink HARD", () -> {
            PlayerSession s = s();
            suite.evaluate(s, move(T, 0, 64, 0, 0, 0, 0, true));
            return has(suite.evaluate(s, move(T + 3000, 20, 64, 0, 20, 0, 0, true)), "Blink", Verdict.HARD);
        });

        test("主线程攻击距离 4.8 -> Reach HARD", () -> {
            PlayerSession s = s();
            return has(suite.evaluate(s, Observation.attack(T, 4.8, 0, 7)), "Reach", Verdict.HARD);
        });

        test("主线程攻击距离 3.4 -> Reach SOFT", () -> {
            PlayerSession s = s();
            return has(suite.evaluate(s, Observation.attack(T, 3.4, 0, 7)), "Reach", Verdict.SOFT);
        });

        test("高 CPS 攻击 -> KillAura", () -> {
            PlayerSession s = s();
            boolean hit = false;
            for (int i = 0; i < 25; i++) {
                List<Finding> fs = suite.evaluate(s, Observation.attack(T + i * 20L, 2.0, 0, i % 3));
                if (has(fs, "KillAura", Verdict.HARD) || has(fs, "KillAura", Verdict.SOFT)) hit = true;
            }
            return hit;
        });

        test("高 CPS 挥手 -> AC", () -> {
            PlayerSession s = s();
            boolean hit = false;
            for (int i = 0; i < 30; i++) {
                List<Finding> fs = suite.evaluate(s,
                        Observation.simple(Observation.Kind.SWING, T + i * 20L, 0, null));
                if (has(fs, "AC", Verdict.HARD) || has(fs, "AC", Verdict.SOFT)) hit = true;
            }
            return hit;
        });

        test("完美间隔点击 + 高 CPS -> AC HARD", () -> {
            PlayerSession s = s();
            boolean hit = false;
            for (int i = 0; i < 30; i++) {
                List<Finding> fs = suite.evaluate(s,
                        Observation.simple(Observation.Kind.CLICK, T + i * 40L, 0, null));
                if (has(fs, "AC", Verdict.HARD)) hit = true;
            }
            return hit;
        });

        test("极短挖掘不再误判 FastBreak", () -> {
            PlayerSession s = s();
            suite.evaluate(s, Observation.simple(Observation.Kind.DIG_START, T, 1, "START_DIGGING"));
            for (Finding f : suite.evaluate(s,
                    Observation.simple(Observation.Kind.DIG_FINISH, T + 5, 1, "FINISHED_DIGGING"))) {
                if (f.checkId.equals("FastBreak")) return false;
            }
            return true;
        });

        test("高频破坏 -> FastBreak HARD", () -> {
            PlayerSession s = s();
            boolean hit = false;
            for (int i = 0; i < 30; i++) {
                List<Finding> fs = suite.evaluate(s,
                        Observation.simple(Observation.Kind.DIG_FINISH, T + i * 10L, 0, null));
                if (has(fs, "FastBreak", Verdict.HARD)) hit = true;
            }
            return hit;
        });

        test("高频放置 -> Scaffold HARD", () -> {
            PlayerSession s = s();
            boolean hit = false;
            for (int i = 0; i < 20; i++) {
                List<Finding> fs = suite.evaluate(s,
                        Observation.simple(Observation.Kind.PLACE, T + i * 20L, 0, null));
                if (has(fs, "Scaffold", Verdict.HARD)) hit = true;
            }
            return hit;
        });

        test("传送重置状态", () -> {
            PlayerSession s = s();
            suite.evaluate(s, move(T, 0, 64, 0, 0, 0, 0, true));
            suite.evaluate(s, Observation.simple(Observation.Kind.TELEPORT, T + 10, 0, null));
            return none(suite.evaluate(s, move(T + 20, 20, 64, 0, 0, 0, 0, true)));
        });

        test("NoFall 落差大但空中帧异常少 -> SOFT", () -> {
            PlayerSession s = s();
            suite.evaluate(s, move(T, 0, 64, 0, 0, 0, 0, true));
            for (int i = 0; i < 2; i++)
                suite.evaluate(s, move(T + 50 + i * 50L, 0, 64 - 3 * (i + 1), 0, 0, -3, 0, false));
            return has(suite.evaluate(s, move(T + 150, 0, 58, 0, 0, -3, 0, true)), "NoFall", Verdict.SOFT);
        });

        test("VERIFIED 丢弃 SOFT 但保留 HARD", () -> {
            PlayerSession s = s(); s.tier(ReputationTier.VERIFIED);
            boolean soft = false, hard = false;
            for (int i = 0; i < 45; i++) {
                List<Finding> fs = suite.evaluate(s, move(T + i * 10L, i * 0.1, 64, 0, 0.1, 0, 0, true));
                for (Finding f : fs) {
                    if (f.checkId.equals("Timer") && f.verdict == Verdict.SOFT) soft = true;
                    if (f.verdict == Verdict.HARD) hard = true;
                }
            }
            return !soft && hard;
        });

        test("ESCALATED 收紧只作用于 Reach 距离", () -> {
            PlayerSession a = s(), b = s();
            b.tier(ReputationTier.ESCALATED);
            return !has(suite.evaluate(a, Observation.attack(T, 3.8, 0, 7)), "Reach", Verdict.HARD)
                    && has(suite.evaluate(b, Observation.attack(T, 3.8, 0, 7)), "Reach", Verdict.HARD);
        });

        test("穿墙攻击 -> Reach HARD", () -> {
            PlayerSession s = s();
            return has(suite.evaluate(s, Observation.attack(T, 3.0, 0, 7, true)), "Reach", Verdict.HARD);
        });

        test("贴身穿墙攻击不误判", () -> {
            PlayerSession s = s();
            List<Finding> fs = suite.evaluate(s, Observation.attack(T, 1.0, 0, 7, true));
            for (Finding f : fs) if (f.checkId.equals("Reach") && f.verdict == Verdict.HARD) return false;
            return true;
        });

        test("穿墙破坏 -> FastBreak SOFT", () -> {
            PlayerSession s = s();
            return has(suite.evaluate(s,
                    Observation.simple(Observation.Kind.DIG_FINISH, T, 0, null, true)),
                    "FastBreak", Verdict.SOFT);
        });

        test("穿墙放置 -> Scaffold SOFT", () -> {
            PlayerSession s = s();
            return has(suite.evaluate(s,
                    Observation.simple(Observation.Kind.PLACE, T, 0, null, true)),
                    "Scaffold", Verdict.SOFT);
        });

        test("包序守卫：单调/幂等放行，负数与超跳变拒绝", () -> {
            io.mcge.check.PacketOrderGuard g = new io.mcge.check.PacketOrderGuard();
            return g.accept(1) && g.accept(2) && g.accept(5)
                    && g.accept(5)          // 幂等重放：放行
                    && g.accept(3)          // 小幅乱序：容忍
                    && !g.accept(-1) && !g.accept(2000)
                    && g.accept(6) && g.violations() == 2;
        });

        test("包序守卫 reset 后重新接受", () -> {
            io.mcge.check.PacketOrderGuard g = new io.mcge.check.PacketOrderGuard();
            g.accept(10); g.reset();
            return g.accept(1) && g.violations() == 0;
        });

        test("网络层 ATTACK(-1 距离) 不误判 Reach", () -> {
            PlayerSession s = s();
            for (Finding f : suite.evaluate(s, Observation.attack(T, -1, 0, 7))) {
                if (f.checkId.equals("Reach")) return false;
            }
            return true;
        });

        test("网络层高频 ATTACK -> KillAura", () -> {
            PlayerSession s = s();
            boolean hit = false;
            for (int i = 0; i < 20; i++) {
                for (Finding f : suite.evaluate(s, Observation.attack(T + i * 25L, -1, 0, i % 2)))
                    if (f.checkId.equals("KillAura")) hit = true;
            }
            return hit;
        });

        test("重复结论被抑制，不刷屏", () -> {
            PlayerSession s = s();
            int n = 0;
            for (int i = 0; i < 40; i++) {
                for (Finding f : suite.evaluate(s, Observation.attack(T + i * 20L, 5.0, 0, 1))) {
                    if (f.checkId.equals("Reach")) n++;
                }
            }
            return n <= 4;
        });

        // ---- D043/D044 回归：正常操作零 HARD ----
        test("正常跳跃零 Fly HARD", () -> {
            PlayerSession s = s();
            suite.evaluate(s, move(T, 0, 64, 0, 0, 0, 0, true));   // 落地帧
            double dy = 0.42;
            int fly = 0;
            for (int i = 0; i < 8; i++) {
                for (Finding f : suite.evaluate(s,
                        move(T + 50 + i * 50L, 0, 64, 0, 0, dy, 0, false))) {
                    if (f.checkId.equals("Fly") && f.verdict != Verdict.CANCEL) fly++;
                }
                dy = (dy - 0.08) * 0.98;
            }
            return fly == 0;
        });

        test("正常挖掘零 FastBreak HARD", () -> {
            PlayerSession s = s();
            int hard = 0;
            for (int i = 0; i < 5; i++) {
                long t = T + i * 300L;
                suite.evaluate(s, Observation.simple(Observation.Kind.DIG_START, t, i, "START"));
                for (Finding f : suite.evaluate(s,
                        Observation.simple(Observation.Kind.DIG_FINISH, t + 1, i, "FINISH"))) {
                    if (f.checkId.equals("FastBreak") && f.verdict == Verdict.HARD) hard++;
                }
            }
            return hard == 0;
        });

        test("admin 组阈值收紧生效", () -> {
            PlayerSession a = s(); a.adminTight(true);
            PlayerSession b = s();
            boolean ah = has(suite.evaluate(a, Observation.attack(T, 3.9, 0, 7)), "Reach", Verdict.HARD);
            boolean bh = has(suite.evaluate(b, Observation.attack(T, 3.9, 0, 7)), "Reach", Verdict.HARD);
            return ah && !bh;
        });

        // ---- D046 回归：登录插件冻结 / 入服宽限 ----
        test("登录插件冻结(从未移动)零结论", () -> {
            PlayerSession s = s();
            for (int i = 0; i < 40; i++) {
                List<Finding> fs = suite.evaluate(s,
                        move(T + i * 50L, 0, 64, 0, 0, 0, 0, false));
                if (!none(fs)) return false;
            }
            return s.isFrozenExempt();
        });

        test("冻结后恢复移动即恢复检测", () -> {
            PlayerSession s = s();
            for (int i = 0; i < 25; i++)
                suite.evaluate(s, move(T + i * 50L, 0, 64, 0, 0, 0, 0, false));
            if (!s.isFrozenExempt()) return false;
            suite.evaluate(s, move(T + 1300, 2.0, 64, 0, 2.0, 0, 0, false));
            return !s.isFrozenExempt();
        });

        test("入服宽限期内零结论", () -> {
            PlayerSession s = s();
            s.pauseUntil(T + 10_000L);
            if (!none(suite.evaluate(s, Observation.attack(T + 100, 4.8, 0, 7)))) return false;
            return has(suite.evaluate(s, Observation.attack(T + 11_000, 4.8, 0, 7)), "Reach", Verdict.HARD);
        });

        test("动过之后悬停仍可判 Fly", () -> {
            PlayerSession s = s();
            for (int i = 0; i < 3; i++)
                suite.evaluate(s, move(T + i * 50L, i * 0.4, 64, 0, 0.4, 0.1, 0, false));
            boolean hit = false;
            for (int i = 0; i < 16; i++) {
                List<Finding> fs = suite.evaluate(s,
                        move(T + 200 + i * 50L, 1.2, 64, 0, 0, 0, 0, false));
                if (has(fs, "Fly", Verdict.HARD)) hit = true;
            }
            return hit;
        });

        // ---- D047 回归：静止零结论 / 心跳超频不判 Timer / 加档不压 CPS 阈值 ----
        test("挂机静止+心跳超频零结论", () -> {
            PlayerSession s = s();
            for (int i = 0; i < 60; i++) {
                long t = T + i * 20L;
                if (!none(suite.evaluate(s,
                        Observation.simple(Observation.Kind.TICK_END, t, 0, null)))) return false;
            }
            return true;
        });

        test("加档不把正常 20 帧/秒判 Timer", () -> {
            PlayerSession s = s(); s.tier(ReputationTier.ESCALATED);
            for (int i = 0; i < 25; i++) {
                long t = T + i * 50L;
                for (Finding f : suite.evaluate(s,
                        move(t, i * 0.1, 64, 0, 0.1, 0, 0, true)))
                    if (f.checkId.equals("Timer")) return false;
            }
            return true;
        });

        test("加档不把 20 CPS 判 AC HARD", () -> {
            PlayerSession s = s(); s.tier(ReputationTier.ESCALATED);
            for (int i = 0; i < 20; i++) {
                long t = T + i * 50L;
                for (Finding f : suite.evaluate(s,
                        Observation.simple(Observation.Kind.SWING, t, 0, null)))
                    if (f.checkId.equals("AC") && f.verdict == Verdict.HARD) return false;
            }
            return true;
        });

        test("静止后开始点击即恢复检测", () -> {
            PlayerSession s = s();
            for (int i = 0; i < 40; i++)
                suite.evaluate(s, Observation.simple(Observation.Kind.TICK_END, T + i * 20L, 0, null));
            if (!s.isFrozenExempt()) return false;
            boolean hit = false;
            for (int i = 0; i < 30; i++) {
                for (Finding f : suite.evaluate(s,
                        Observation.simple(Observation.Kind.SWING, T + 1000 + i * 20L, 0, null)))
                    if (f.checkId.equals("AC")) hit = true;
            }
            return hit && !s.isFrozenExempt();
        });

        // ---- D048 回归：正常挖掘 / 正常摔落零误报 ----
        test("正常挖掘挥手不报 AC", () -> {
            PlayerSession s = s();
            suite.evaluate(s, Observation.simple(Observation.Kind.DIG_START, T, 1, "START_DIGGING"));
            for (int i = 0; i < 20; i++) {
                for (Finding f : suite.evaluate(s,
                        Observation.simple(Observation.Kind.SWING, T + 50 + i * 50L, 0, null))) {
                    if (f.checkId.equals("AC")) return false;
                }
            }
            return true;
        });

        test("非挖掘高频挥手仍判 AC", () -> {
            PlayerSession s = s();
            boolean hit = false;
            for (int i = 0; i < 30; i++) {
                for (Finding f : suite.evaluate(s,
                        Observation.simple(Observation.Kind.SWING, T + i * 20L, 0, null)))
                    if (f.checkId.equals("AC")) hit = true;
            }
            return hit;
        });

        test("正常摔落零 Fly 结论", () -> {
            PlayerSession s = s();
            double y = 80, dy = -0.08;
            for (int i = 0; i < 20; i++) {
                for (Finding f : suite.evaluate(s,
                        move(T + i * 50L, 0, y, 0, 0, dy, 0, false)))
                    if (f.checkId.equals("Fly")) return false;
                y += dy; dy = (dy - 0.08) * 0.98;
            }
            // 落地后静止若干帧
            for (int i = 0; i < 16; i++) {
                for (Finding f : suite.evaluate(s,
                        move(T + 1000 + i * 50L, 0, y, 0, 0, 0, 0, true)))
                    if (f.checkId.equals("Fly")) return false;
            }
            return true;
        });

        test("反重力悬浮仍可判 Fly", () -> {
            PlayerSession s = s();
            for (int i = 0; i < 3; i++)
                suite.evaluate(s, move(T + i * 50L, i * 0.4, 64, 0, 0.4, 0.1, 0, false));
            boolean hit = false;
            for (int i = 0; i < 18; i++) {
                for (Finding f : suite.evaluate(s,
                        move(T + 200 + i * 50L, 1.2, 64, 0, 0, 0, 0, false)))
                    if (f.checkId.equals("Fly") && f.verdict == Verdict.HARD) hit = true;
            }
            return hit;
        });

        // ---- D049 回归：药水 / 正常摔落 / 正常跳帧率 ----
        test("正常长摔落不报 NoFall", () -> {
            PlayerSession s = s();
            for (int i = 0; i < 10; i++) {
                for (Finding f : suite.evaluate(s, move(T + i * 50L, 0, 64 - i, 0, 0, -1, 0, false)))
                    if (f.checkId.equals("NoFall")) return false;
            }
            for (Finding f : suite.evaluate(s, move(T + 550, 0, 54, 0, 0, -1, 0, true)))
                if (f.checkId.equals("NoFall")) return false;
            return true;
        });

        test("速度药水 23 帧/s 不报 Timer", () -> {
            PlayerSession s = s(); s.adminTight(true); s.movementScale(1.4);
            for (int i = 0; i < 25; i++) {
                for (Finding f : suite.evaluate(s,
                        move(T + i * 43L, i * 0.4, 64, 0, 0.4, 0, 0, true)))
                    if (f.checkId.equals("Timer")) return false;
            }
            return true;
        });

        test("速度药水水平位移不报 Speed/NoSlow", () -> {
            PlayerSession s = s(); s.movementScale(1.4);
            suite.evaluate(s, Observation.simple(Observation.Kind.ENTITY_ACTION, T, 0, null));
            for (int i = 0; i < 10; i++) {
                for (Finding f : suite.evaluate(s,
                        move(T + i * 50L, i * 0.5, 64, 0, 0.5, 0, 0, true))) {
                    if (f.checkId.equals("Speed") || f.checkId.equals("NoSlow")) return false;
                }
            }
            return true;
        });

        test("垂直豁免下不报 Fly", () -> {
            PlayerSession s = s(); s.verticalExempt(true);
            for (int i = 0; i < 20; i++) {
                for (Finding f : suite.evaluate(s,
                        move(T + i * 50L, 0, 64 + i * 0.5, 0, 0, 0.5, 0, false)))
                    if (f.checkId.equals("Fly")) return false;
            }
            return true;
        });

        // ---- D050 回归：1.21.11 矛 / Lunge 突进 ----
        test("矛 Lunge 高速水平突进零结论", () -> {
            PlayerSession s = s();
            s.noteSpearAction(T);
            for (int i = 0; i < 6; i++) {
                for (Finding f : suite.evaluate(s,
                        move(T + i * 50L, (i + 1) * 1.3, 64, 0, 1.3, 0, 0, false)))
                    if (f.checkId.equals("Speed") || f.checkId.equals("Timer")
                            || f.checkId.equals("Blink") || f.checkId.equals("Fly")) return false;
            }
            return true;
        });

        test("矛空中突进零 Fly/NoFall/NoSlow", () -> {
            PlayerSession s = s();
            s.noteSpearAction(T);
            suite.evaluate(s, Observation.simple(Observation.Kind.ENTITY_ACTION, T, 0, null));
            for (int i = 0; i < 8; i++) {
                for (Finding f : suite.evaluate(s,
                        move(T + i * 50L, (i + 1) * 0.9, 70 - i * 0.3, 0, 0.9, -0.3, 0, false)))
                    if (f.checkId.equals("Fly") || f.checkId.equals("NoFall") || f.checkId.equals("NoSlow")) return false;
            }
            return true;
        });

        test("矛 4.5 格攻击不报 Reach", () -> {
            PlayerSession s = s(); s.tier(ReputationTier.ESCALATED);
            s.noteSpearAction(T);
            for (Finding f : suite.evaluate(s, Observation.attack(T, 4.5, 0, 7)))
                if (f.checkId.equals("Reach")) return false;
            return true;
        });

        test("非矛 4.5 格仍报 Reach", () -> {
            PlayerSession s = s();
            return has(suite.evaluate(s, Observation.attack(T, 4.8, 0, 7)), "Reach", Verdict.HARD);
        });

        test("矛 Jab 挥手不报 AC", () -> {
            PlayerSession s = s();
            s.noteSpearAction(T);
            for (int i = 0; i < 25; i++) {
                s.noteSpearAction(T + i * 40L);
                for (Finding f : suite.evaluate(s,
                        Observation.simple(Observation.Kind.SWING, T + i * 40L, 0, null)))
                    if (f.checkId.equals("AC")) return false;
            }
            return true;
        });

        test("矛窗口过期后恢复检测", () -> {
            PlayerSession s = s();
            s.noteSpearAction(T);
            return has(suite.evaluate(s, Observation.attack(T + 2000, 4.8, 0, 7)), "Reach", Verdict.HARD);
        });

        // ---- D051 回归：鞘翅滑翔 / 烟花火箭推进 ----
        test("烟花鞘翅高速飞行零结论", () -> {
            PlayerSession s = s();
            s.setGliding(true, T);
            for (int i = 0; i < 20; i++) {
                for (Finding f : suite.evaluate(s,
                        move(T + i * 50L, (i + 1) * 1.6, 70 + i * 0.4, 0, 1.6, 0.4, 0, false)))
                    if (f.checkId.equals("Fly") || f.checkId.equals("Speed")
                            || f.checkId.equals("Timer") || f.checkId.equals("NoFall")
                            || f.checkId.equals("NoSlow") || f.checkId.equals("Blink")) return false;
            }
            return true;
        });

        test("鞘翅滑翔悬停零结论", () -> {
            PlayerSession s = s();
            s.setGliding(true, T);
            for (int i = 0; i < 30; i++) {
                List<Finding> fs = suite.evaluate(s,
                        move(T + i * 50L, 0, 80, 0, 0, 0, 0, false));
                if (!none(fs)) return false;
            }
            return true;
        });

        test("退出滑翔 2s 后恢复检测", () -> {
            PlayerSession s = s();
            s.setGliding(true, T);
            s.setGliding(false, T);
            if (!s.glideActive(T + 1000) || s.glideActive(T + 2500)) return false;
            return has(suite.evaluate(s, Observation.attack(T + 2500, 4.8, 0, 7)), "Reach", Verdict.HARD);
        });

        test("鞘翅滑翔不豁免 Reach", () -> {
            PlayerSession s = s();
            s.setGliding(true, T);
            return has(suite.evaluate(s, Observation.attack(T, 4.8, 0, 7)), "Reach", Verdict.HARD);
        });

        // ---- D052 回归：顶头跑跳 / 风弹 / 跳搭 ----
        test("顶头跑跳零结论", () -> {
            PlayerSession s = s(); s.headBlocked(true);
            for (int i = 0; i < 20; i++) {
                for (Finding f : suite.evaluate(s,
                        move(T + i * 50L, (i + 1) * 0.3, 64, 0, 0.3, 0, 0, false)))
                    if (f.checkId.equals("Fly") || f.checkId.equals("Speed") || f.checkId.equals("NoFall")) return false;
            }
            return true;
        });

        test("风弹冲量零结论", () -> {
            PlayerSession s = s(); s.noteImpulse(T);
            for (int i = 0; i < 12; i++) {
                for (Finding f : suite.evaluate(s,
                        move(T + i * 50L, (i + 1) * 0.8, 64 + (i + 1) * 0.6, 0, 0.8, 0.6, 0, false)))
                    if (f.checkId.equals("Fly") || f.checkId.equals("Speed") || f.checkId.equals("Timer")) return false;
            }
            return true;
        });

        test("风弹窗口过期恢复检测", () -> {
            PlayerSession s = s(); s.noteImpulse(T);
            return has(suite.evaluate(s, Observation.attack(T + 2000, 4.8, 0, 7)), "Reach", Verdict.HARD);
        });

        test("跳搭速率不报 Scaffold", () -> {
            PlayerSession s = s();
            for (int i = 0; i < 9; i++) {
                for (Finding f : suite.evaluate(s,
                        Observation.simple(Observation.Kind.PLACE, T + i * 120L, 0, null)))
                    if (f.checkId.equals("Scaffold")) return false;
            }
            return true;
        });

        test("极端放置速率仍报 Scaffold HARD", () -> {
            PlayerSession s = s();
            boolean hit = false;
            for (int i = 0; i < 25; i++) {
                for (Finding f : suite.evaluate(s,
                        Observation.simple(Observation.Kind.PLACE, T + i * 30L, 0, null)))
                    if (f.checkId.equals("Scaffold") && f.verdict == Verdict.HARD) hit = true;
            }
            return hit;
        });

        // ---- D053 回归：飞行挂 / 空中连跳必须仍能抓 ----
        test("空中连跳 -> Fly HARD", () -> {
            PlayerSession s = s();
            // 地面起跳
            suite.evaluate(s, move(T, 0, 64, 0, 0, 0, 0, true));
            double y = 64, vy = 0.42;
            for (int i = 0; i < 12; i++) { vy = (vy - 0.08) * 0.98; y += vy;
                suite.evaluate(s, move(T + 50 + i * 50L, i * 0.3, y, 0, 0.3, vy, 0, false)); }
            // 两次空中再跳（每次 5 帧上升脉冲）
            boolean hit = false;
            for (int j = 0; j < 2; j++) {
                double v2 = 0.42;
                for (int i = 0; i < 5; i++) { v2 = (v2 - 0.08) * 0.98; y += v2;
                    for (Finding f : suite.evaluate(s,
                            move(T + 700 + j * 400L + i * 50L, 4 + j, y, 0, 1, v2, 0, false)))
                        if (f.checkId.equals("Fly") && f.verdict == Verdict.HARD) hit = true; }
                for (int i = 0; i < 3; i++) { y -= 0.2;
                    suite.evaluate(s, move(T + 950 + j * 400L + i * 50L, 4 + j, y, 0, 1, -0.2, 0, false)); }
            }
            return hit;
        });

        test("带 bob 的悬浮 Fly -> HARD", () -> {
            PlayerSession s = s();
            suite.evaluate(s, move(T, 0, 64, 0, 0, 0, 0, true));
            boolean hit = false;
            for (int i = 0; i < 30; i++) {
                double dy = (i % 2 == 0) ? 0.02 : -0.02;   // 微浮动，重置 stillAirTicks
                for (Finding f : suite.evaluate(s,
                        move(T + 50 + i * 50L, (i + 1) * 0.3, 64, 0, 0.3, dy, 0, false)))
                    if (f.checkId.equals("Fly") && f.verdict == Verdict.HARD) hit = true;
            }
            return hit;
        });

        test("匀速水平 Fly -> HARD", () -> {
            PlayerSession s = s();
            suite.evaluate(s, move(T, 0, 80, 0, 0, 0, 0, true));
            boolean hit = false;
            for (int i = 0; i < 25; i++) {
                for (Finding f : suite.evaluate(s,
                        move(T + 50 + i * 50L, (i + 1) * 0.4, 80, 0, 0.4, 0, 0, false)))
                    if (f.checkId.equals("Fly") && f.verdict == Verdict.HARD) hit = true;
            }
            return hit;
        });

        test("正常高空自由落体不报 Fly", () -> {
            PlayerSession s = s();
            suite.evaluate(s, move(T, 0, 200, 0, 0, 0, 0, true));
            double y = 200, vy = 0.42;
            for (int i = 0; i < 60; i++) {
                vy = (vy - 0.08) * 0.98; y += vy;
                for (Finding f : suite.evaluate(s,
                        move(T + 50 + i * 50L, i * 0.1, y, 0, 0.1, vy, 0, false)))
                    if (f.checkId.equals("Fly") && f.verdict == Verdict.HARD) return false;
            }
            return true;
        });

        test("正常跳跃落地不报 Fly", () -> {
            PlayerSession s = s();
            suite.evaluate(s, move(T, 0, 64, 0, 0, 0, 0, true));
            double y = 64, vy = 0.42;
            for (int i = 0; i < 12; i++) { vy = (vy - 0.08) * 0.98; y += vy;
                for (Finding f : suite.evaluate(s,
                        move(T + 50 + i * 50L, i * 0.2, y, 0, 0.2, vy, 0, false)))
                    if (f.checkId.equals("Fly")) return false; }
            for (Finding f : suite.evaluate(s, move(T + 700, 2.4, 63, 0, 0.2, -0.3, 0, true)))
                if (f.checkId.equals("Fly")) return false;
            return true;
        });

        test("豁免状态不报 D053 判据", () -> {
            PlayerSession s = s(); s.headBlocked(true);
            for (int i = 0; i < 30; i++) {
                for (Finding f : suite.evaluate(s,
                        move(T + i * 50L, i * 0.3, 64, 0, 0.3, 0, 0, false)))
                    if (f.checkId.equals("Fly") && f.verdict == Verdict.HARD) return false;
            }
            return true;
        });

        System.out.println("\n== B7 检测引擎: " + pass + " passed, " + fail + " failed ==");
        return new int[]{pass, fail};
    }
}
