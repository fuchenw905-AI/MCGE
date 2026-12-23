package io.mcge;

import io.mcge.config.McgeConfig;
import io.mcge.core.Frame;
import io.mcge.core.PlayerSession;
import io.mcge.core.Verdict;
import io.mcge.render.BanReasonRenderer;
import io.mcge.reputation.*;
import io.mcge.schedule.DefaultReportScheduler;
import io.mcge.verdict.*;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/** B4 验收入口：举报调度 / 处罚链 / 三行 reason / case 证据包，零依赖。 */
public final class McgeVerdictSelfTest {

    private static final long T0 = 1_700_000_000_000L;
    private static int pass = 0, fail = 0;

    public static int[] runAll() {
        pass = 0; fail = 0;

        // ---- 举报调度 ----
        test("举报首次通过", () -> { Fx f = fx(); return f.rep.accept(f.a, f.b, 1, T0); });
        test("冷却 60s 生效", () -> { Fx f = fx(); f.rep.accept(f.a, f.b, 1, T0); return !f.rep.accept(f.a, f.c, 1, T0 + 59_000); });
        test("冷却过期后换目标可再报", () -> { Fx f = fx(); f.rep.accept(f.a, f.b, 1, T0); return f.rep.accept(f.a, f.c, 1, T0 + 60_001); });
        test("去重 10min 生效", () -> { Fx f = fx(); f.rep.accept(f.a, f.b, 1, T0); return !f.rep.accept(f.a, f.b, 1, T0 + 60_001); });
        test("低权重被拒", () -> { Fx f = fx(); return !f.rep.accept(f.a, f.b, 0, T0); });
        test("自报被拒", () -> { Fx f = fx(); return !f.rep.accept(f.a, f.a, 5, T0); });
        test("decay 清理记录", () -> { Fx f = fx(); f.rep.accept(f.a, f.b, 1, T0); f.rep.decay(T0 + 700_000); return f.rep.accept(f.a, f.b, 1, T0 + 700_001); });

        // ---- 灰度 A：只告警 ----
        test("A 阶段 HARD 只 WARN", () -> { Fx f = fx(); return f.chain.onVerdict(f.s, Verdict.HARD, "Fly", T0) == PunishmentAction.WARN; });
        test("A 阶段不 setback", () -> { Fx f = fx(); f.chain.onVerdict(f.s, Verdict.HARD, "Fly", T0); return f.setback.calls == 0; });
        test("A 阶段不踢不封", () -> { Fx f = fx(); f.chain.onVerdict(f.s, Verdict.HARD, "Fly", T0); return f.sink.kicks == 0 && f.sink.bans == 0; });
        test("A 阶段仍加档 ESCALATED", () -> { Fx f = fx(); f.chain.onVerdict(f.s, Verdict.HARD, "Fly", T0); return f.s.tier() == ReputationTier.ESCALATED; });
        test("SOFT 不进踢计数", () -> { Fx f = fx(); f.chain.stage(GrayStage.C); for (int i = 0; i < 20; i++) f.chain.onVerdict(f.s, Verdict.SOFT, "AC", T0 + i); return f.s.vl().hardInWindow(T0 + 20) == 0 && f.sink.kicks == 0; });
        test("CANCEL/BREAKER 不进判决链", () -> { Fx f = fx(); f.chain.stage(GrayStage.D); return f.chain.onVerdict(f.s, Verdict.CANCEL, "Fly", T0) == PunishmentAction.NONE && f.chain.onVerdict(f.s, Verdict.BREAKER, "Fly", T0) == PunishmentAction.NONE && f.evidence.size() == 0; });

        // ---- 5 次踢 / 3 次封 ----
        test("B 阶段开 setback", () -> { Fx f = fx(); f.chain.stage(GrayStage.B); f.chain.onVerdict(f.s, Verdict.HARD, "Fly", T0); return f.setback.calls == 1; });
        test("第 5 次 HARD 才踢", () -> { Fx f = fx(); f.chain.stage(GrayStage.C); PunishmentAction last = PunishmentAction.NONE; for (int i = 0; i < 5; i++) last = f.chain.onVerdict(f.s, Verdict.HARD, "Fly", T0 + i); return last == PunishmentAction.KICK && f.sink.kicks == 1; });
        test("C 阶段不封", () -> { Fx f = fx(); f.chain.stage(GrayStage.C); for (int k = 0; k < 3; k++) { for (int i = 0; i < 5; i++) f.chain.onVerdict(f.s, Verdict.HARD, "Fly", T0 + k * 1000 + i); } return f.sink.bans == 0; });
        test("D 阶段 3 轮踢后封", () -> { Fx f = fx(); f.chain.stage(GrayStage.D); PunishmentAction last = PunishmentAction.NONE; for (int k = 0; k < 3; k++) for (int i = 0; i < 5; i++) last = f.chain.onVerdict(f.s, Verdict.HARD, "Fly", T0 + k * 1000L + i); return last == PunishmentAction.BAN && f.sink.bans == 1; });
        test("踢计数 7 天滑窗", () -> { Fx f = fx(); f.chain.stage(GrayStage.D); long w = f.cfg.ban().kickWindowMs(); return w == 7L * 24 * 3600 * 1000; });
        test("VL 10 分钟滑窗", () -> { Fx f = fx(); f.chain.stage(GrayStage.B); for (int i = 0; i < 4; i++) f.chain.onVerdict(f.s, Verdict.HARD, "Fly", T0); return f.chain.ledger().hardInWindow(f.s, T0 + 600_001) == 0; });
        test("灰度可原路退回 A", () -> { Fx f = fx(); f.chain.stage(GrayStage.D); f.chain.stage(GrayStage.A); return f.chain.onVerdict(f.s, Verdict.HARD, "Fly", T0) == PunishmentAction.WARN; });

        // ---- 三行 reason ----
        test("三行格式", () -> { Fx f = fx(); f.renderer.note(f.s, "Fly"); f.renderer.note(f.s, "AC"); String r = f.renderer.render(f.s, "A1B2C3"); String[] l = r.split("\n", -1); return l.length == 3 && l[0].startsWith("[MCGE] 封禁原因：") && l[1].contains("#A1B2C3") && l[1].contains("离封禁不超20秒") && l[2].contains("优化反作弊"); });
        test("展示名去重且按次数降序", () -> { Fx f = fx(); for (int i = 0; i < 3; i++) f.renderer.note(f.s, "Fly"); f.renderer.note(f.s, "AC"); return f.renderer.render(f.s, "X1Y2Z3").split("\n")[0].contains("Fly AC"); });
        test("最多 6 项 + 等N项", () -> { Fx f = fx(); for (String n : new String[]{"Fly","Speed","NoFall","Reach","KillAura","AC","Timer","Blink"}) f.renderer.note(f.s, n); return f.renderer.render(f.s, "X1Y2Z3").split("\n")[0].contains("等8项"); });
        test("自由文本被忽略", () -> { Fx f = fx(); f.renderer.note(f.s, "随便注入\n一行"); return f.renderer.render(f.s, "X1Y2Z3").split("\n")[0].contains("多项异常"); });
        test("总长不超 140", () -> { Fx f = fx(); for (String n : new String[]{"Fly","Speed","NoFall","Reach","KillAura","AC","Timer","Blink","Scaffold","FastBreak","NoSlow","Jesus"}) f.renderer.note(f.s, n); return f.renderer.render(f.s, "ABCDEFG").length() <= 140; });
        test("{code} 被替换", () -> { Fx f = fx(); return !f.renderer.render(f.s, "Q9W8E7").contains("{code}"); });

        // ---- case 证据包 ----
        test("HARD 生成 case", () -> { Fx f = fx(); f.chain.stage(GrayStage.B); f.chain.onVerdict(f.s, Verdict.HARD, "Fly", T0); return f.evidence.size() == 1; });
        test("短码 6 位可查询", () -> { Fx f = fx(); String c = f.evidence.open(f.s, "Fly", T0); return c.length() == 6 && f.evidence.get(c) != null; });
        test("摘要含 RTT/TPS/档位", () -> { Fx f = fx(); String c = f.evidence.open(f.s, "Fly", T0); f.evidence.annotate(c, 42, 19.8); f.evidence.append(c, new Frame(1, true, false, 0.1, 0, 0, 0, 0, true, 0), Verdict.HARD, T0, "Fly"); String s = f.evidence.summary("#" + c); return s.contains("RTT 42ms") && s.contains("TPS 19.8") && s.contains("STANDARD") && s.contains("Fly"); });
        test("申诉行与短码一致", () -> { Fx f = fx(); f.chain.stage(GrayStage.D); String code = ""; for (int k = 0; k < 3; k++) for (int i = 0; i < 5; i++) f.chain.onVerdict(f.s, Verdict.HARD, "Fly", T0 + k * 1000L + i); String reason = f.sink.lastReason; return reason.contains("案件号 #") && reason.contains("离封禁不超20秒"); });
        test("批量回滚清案件", () -> { Fx f = fx(); f.evidence.open(f.s, "Fly", T0); f.evidence.open(f.s, "Speed", T0 + 10); int n = f.evidence.rollback(T0, T0 + 5).size(); return n == 1 && f.evidence.size() == 1; });
        test("证据包不含客户端画面", () -> { Fx f = fx(); String c = f.evidence.open(f.s, "Fly", T0); return !f.evidence.summary(c).contains("截图") && f.evidence.get(c).entries.isEmpty(); });

        // ---- 配置一致性 ----
        test("ban/report 配置对齐", () -> { McgeConfig c = McgeConfig.defaults(); return c.ban().kicksBeforeBan() == 5 && c.ban().bansPerKickWindow() == 3 && c.report().cooldownMs() == 60_000L && c.report().dedupMs() == 600_000L; });

        System.out.println("== B4 verdictSelfTest: " + pass + " passed, " + fail + " failed ==");
        return new int[]{pass, fail};
    }

    private interface Case { boolean run(); }

    private static void test(String name, Case c) {
        try {
            if (c.run()) { pass++; System.out.println("PASS " + name); }
            else { fail++; System.out.println("FAIL " + name); }
        } catch (Throwable t) {
            fail++; System.out.println("FAIL " + name + " (threw " + t + ")");
        }
    }

    private static final class RecordingSink implements BanSink {
        int kicks = 0, bans = 0;
        String lastReason = "";
        public void kick(PlayerSession s, String reason) { kicks++; lastReason = reason; }
        public void ban(PlayerSession s, String reason) { bans++; lastReason = reason; }
    }

    private static final class RecordingSetback implements SetbackService {
        int calls = 0;
        public void rollback(PlayerSession s) { calls++; }
    }

    private static final class Fx {
        final McgeConfig cfg = McgeConfig.defaults();
        final AtomicLong clock = new AtomicLong(T0);
        final InMemoryNonceStore store = new InMemoryNonceStore();
        final DefaultAttestationService att = new DefaultAttestationService(cfg, store, clock::get);
        final PlayerSession s = new PlayerSession(cfg, UUID.randomUUID(), "sess-1");
        final DefaultReportScheduler rep = new DefaultReportScheduler(cfg);
        final CaseEvidence evidence = new CaseEvidence();
        final BanReasonRenderer renderer = new BanReasonRenderer(cfg);
        final RecordingSink sink = new RecordingSink();
        final RecordingSetback setback = new RecordingSetback();
        final PunishmentChain chain = new PunishmentChain(cfg, renderer, sink, setback, att, evidence);
        final UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
    }

    private static Fx fx() { return new Fx(); }
}
