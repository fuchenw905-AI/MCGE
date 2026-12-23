package io.mcge.bukkit;

import io.mcge.adapter.packetevents.AttestationDispatch;
import io.mcge.adapter.packetevents.McgePacketListener;
import io.mcge.config.McgeConfig;
import io.mcge.core.PlayerSession;
import io.mcge.core.Verdict;
import io.mcge.firewall.FirewallPipeline;
import io.mcge.render.BanReasonRenderer;
import io.mcge.reputation.*;
import io.mcge.schedule.DefaultReportScheduler;
import io.mcge.verdict.*;
import org.bukkit.entity.Player;

import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * 装配与调度中心：把抽象层各组件接成一条链，供插件主类与命令调用。
 * 抽象层保持零 Bukkit 依赖，类型转换只发生在这里。
 */
public final class McgeDispatch implements McgePacketListener.SessionResolver {

    private final McgeConfig cfg;
    private final McgePlugin plugin;
    private final SessionRegistry registry;
    private final InMemoryNonceStore store;
    private final DefaultAttestationService attestation;
    private final FirewallPipeline firewall;
    private final DefaultReportScheduler reportScheduler;
    private final CaseEvidence evidence;
    private final BanReasonRenderer renderer;
    private final PunishmentChain chain;
    private final PlayAttestationDispatch sender;
    private final LongSupplier nowMs;

    public McgeDispatch(McgeConfig cfg, McgePlugin plugin, LongSupplier nowMs) {
        this.cfg = cfg;
        this.plugin = plugin;
        this.nowMs = nowMs;
        this.registry = new SessionRegistry(cfg);
        this.store = new InMemoryNonceStore();
        this.attestation = new DefaultAttestationService(cfg, store, nowMs);
        this.firewall = new FirewallPipeline(cfg);
        this.reportScheduler = new DefaultReportScheduler(cfg);
        this.evidence = new CaseEvidence();
        this.renderer = new BanReasonRenderer(cfg);
        this.sender = new PlayAttestationDispatch(plugin, cfg.attest().channel(), registry);
        this.chain = new PunishmentChain(cfg, renderer, new BukkitBanSink(),
                new BukkitSetbackService(plugin), attestation, evidence);
        this.chain.stage(McgeConfigLoader.grayStage(plugin));

        // L0 熔断 → 撤销 VERIFIED 降采样
        this.firewall.setAttestation(attestation);
        // 加档时记 tier 变迁（case 证据包由 PunishmentChain 在 HARD 时开启）
        this.attestation.setEscalationListener((uuid, cause) ->
                plugin.getLogger().info("[MCGE] 加档 " + uuid + " <- " + cause));
    }

    /** 给 PE 监听器用的惰性解析：把 (User, Bukkit Player) 映射到抽象层会话。 */
    @Override
    public PlayerSession resolve(Object user, Object player) {
        if (!(player instanceof Player)) return null;
        Player p = (Player) player;
        if (p.hasPermission("mcge.bypass")) return null;
        return registry.bindUser(user, p.getUniqueId());
    }

    public void onLogout(UUID uuid, Object user) {
        registry.remove(uuid, user);
    }

    /** /report 入口：冷却/去重/权重通过后撤销信誉，走最高检测（D015）；返回精确决策供命令层提示。 */
    public DefaultReportScheduler.Decision report(UUID reporter, UUID target, int weight) {
        DefaultReportScheduler.Decision d = reportScheduler.evaluate(reporter, target, weight, now());
        if (d.accepted()) {
            PlayerSession s = registry.byUuid(target);
            if (s != null) attestation.escalate(s, EscalationCause.REPORT);
        }
        return d;
    }

    /** 任意 check 的判决入口；SOFT 不进踢计数，HARD 走处罚链。 */
    public PunishmentAction onCheck(PlayerSession s, Verdict v, String checkId) {
        renderer.note(s, checkId);
        return chain.onVerdict(s, v, checkId, now());
    }

    /** 每秒调用：ESCALATED 冷却、举报记录清理。 */
    public void tick() {
        long t = now();
        attestation.tickDecay(t);
        reportScheduler.decay(t);
    }

    private long now() { return nowMs.getAsLong(); }

    public McgeConfig cfg() { return cfg; }
    public SessionRegistry registry() { return registry; }
    public DefaultAttestationService attestation() { return attestation; }
    public FirewallPipeline firewall() { return firewall; }
    public CaseEvidence evidence() { return evidence; }
    public BanReasonRenderer renderer() { return renderer; }
    public PunishmentChain chain() { return chain; }
    public PlayAttestationDispatch sender() { return sender; }
    public AttestationDispatch attestationDispatch() { return sender; }
}
