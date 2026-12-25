package io.mcge.verdict;

import io.mcge.config.McgeConfig;
import io.mcge.core.PlayerSession;
import io.mcge.core.Verdict;
import io.mcge.render.BanReasonRenderer;
import io.mcge.reputation.AttestationService;
import io.mcge.reputation.EscalationCause;

import java.util.ArrayDeque;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 判决层：HARD 10 分钟滑窗 → 5 次踢 → 7 天内踢累计 3 次封（D006）。
 * SOFT 不进踢计数；除 L0 熔断外**禁止单点直封**（铁律 5）。
 *
 * 灰度（GrayStage）：A 只告警、B 开 setback、C 开踢、D 开封；每段可原路退回。
 * A 阶段原版基线零 HARD 是硬红线（铁律 6），由 B6 灰度清单验收。
 */
public final class PunishmentChain {

    private final McgeConfig cfg;
    private final ViolationLedger ledger;
    private final BanReasonRenderer renderer;
    private final BanSink sink;
    private final SetbackService setback;
    private final AttestationService attestation;
    private final CaseEvidence evidence;

    private volatile GrayStage stage = GrayStage.A;
    private final Map<UUID, ArrayDeque<Long>> kicks = new ConcurrentHashMap<>();
    /** 近期 HARD 对应的 case 短码，封禁时用于写 reason。 */
    private final Map<UUID, String> lastCase = new ConcurrentHashMap<>();
    /** D046：单个 check 的 SOFT 不再直接加档，避免一条误报把阈值收紧成封禁正反馈。 */
    private final Map<UUID, java.util.Set<String>> softChecks = new ConcurrentHashMap<>();

    public PunishmentChain(McgeConfig cfg, BanReasonRenderer renderer, BanSink sink,
                           SetbackService setback, AttestationService attestation,
                           CaseEvidence evidence) {
        this.cfg = cfg;
        this.ledger = new io.mcge.verdict.ViolationLedgerFactory().create();
        this.renderer = renderer;
        this.sink = sink;
        this.setback = setback;
        this.attestation = attestation;
        this.evidence = evidence;
    }

    public void stage(GrayStage s) { this.stage = s; }
    public GrayStage stage() { return stage; }
    public CaseEvidence evidence() { return evidence; }
    /** 最近一次 HARD 的案件短码，供告警文案与 /mcge case 使用。 */
    public String lastCase(java.util.UUID uuid) { return lastCase.getOrDefault(uuid, ""); }
    public ViolationLedger ledger() { return ledger; }

    /** 唯一判决入口；返回本次实际动作，便于单测与灰度日志。 */
    public PunishmentAction onVerdict(PlayerSession s, Verdict v, String checkId, long nowMs) {
        if (v == Verdict.CANCEL || v == Verdict.BREAKER) return PunishmentAction.NONE;

        // 任意 SOFT/HARD 都触发加档（D015），但 SOFT 不进踢计数
        if (v == Verdict.SOFT) {
            java.util.Set<String> set = softChecks.computeIfAbsent(
                    s.uuid(), u -> ConcurrentHashMap.newKeySet());
            set.add(checkId);
            if (set.size() >= 2) attestation.escalate(s, EscalationCause.SOFT);
            return PunishmentAction.WARN;
        }
        if (v != Verdict.HARD) return PunishmentAction.NONE;

        attestation.escalate(s, EscalationCause.HARD);
        ledger.add(s, checkId, nowMs);
        String code = evidence.open(s, checkId, nowMs);
        lastCase.put(s.uuid(), code);

        GrayStage st = stage;
        if (st == GrayStage.A) return PunishmentAction.WARN;   // 只告警，不 setback 不踢

        if (st.allowSetback() && setback != null) setback.rollback(s);

        int hard = ledger.hardInWindow(s, nowMs);
        if (hard < cfg.ban().kicksBeforeBan()) return PunishmentAction.SETBACK;

        if (!st.allowKick()) return PunishmentAction.SETBACK;

        // 触发一次踢：先清掉本次滑窗计数，避免同一窗口反复踢
        s.vl().clearWindow();
        ArrayDeque<Long> q = kicks.computeIfAbsent(s.uuid(), u -> new ArrayDeque<>());
        q.addLast(nowMs);
        long win = cfg.ban().kickWindowMs();
        while (!q.isEmpty() && nowMs - q.peekFirst() > win) q.pollFirst();

        String codeForKick = lastCase.getOrDefault(s.uuid(), "");
        if (q.size() >= cfg.ban().bansPerKickWindow() && st.allowBan()) {
            String reason = renderer.render(s, codeForKick);
            sink.ban(s, reason);
            return PunishmentAction.BAN;
        }
        sink.kick(s, "[MCGE] 检测异常，案件 #" + codeForKick);
        return PunishmentAction.KICK;
    }

    /** 批量回滚：撤销案件并清空该玩家的踢计数与 VL（D006 配套）；返回被撤销的短码。 */
    public java.util.List<String> rollbackWindow(long fromMs, long toMs) {
        java.util.List<String> removed = evidence.rollback(fromMs, toMs);
        for (ArrayDeque<Long> q : kicks.values()) q.clear();
        return removed;
    }
}
