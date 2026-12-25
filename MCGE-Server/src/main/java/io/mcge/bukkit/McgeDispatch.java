package io.mcge.bukkit;

import io.mcge.adapter.packetevents.AttestationDispatch;
import io.mcge.adapter.packetevents.McgePacketListener;
import io.mcge.check.CheckSink;
import io.mcge.check.CheckSuite;
import io.mcge.check.Finding;
import io.mcge.check.Observation;
import io.mcge.config.McgeConfig;
import io.mcge.core.PlayerSession;
import io.mcge.core.Verdict;
import io.mcge.firewall.FirewallPipeline;
import io.mcge.render.BanReasonRenderer;
import io.mcge.reputation.*;
import io.mcge.schedule.DefaultReportScheduler;
import io.mcge.verdict.*;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * 装配与调度中心：把抽象层各组件接成一条链，供插件主类与命令调用。
 * 抽象层保持零 Bukkit 依赖，类型转换只发生在这里。
 *
 * B7：实现 CheckSink，把 L1/L2/L3 检测结论**真正送进处罚链**。
 * 网络线程只跑纯数学判据；日志/广播/踢封一律排到主线程（铁律 3）。
 */
public final class McgeDispatch implements McgePacketListener.SessionResolver, CheckSink {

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
    private final CheckSuite suite = new CheckSuite();
    private final Map<String, Long> lastLog = new ConcurrentHashMap<>();
    private final java.io.File adminAuditFile;
    private final Object auditLock = new Object();
    private volatile long findingsTotal;
    private volatile long hardTotal;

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
        this.adminAuditFile = new java.io.File(plugin.getDataFolder(), "mcge-admin-audit.log");

        this.firewall.setAttestation(attestation);
        this.attestation.setEscalationListener((uuid, cause) ->
                plugin.getLogger().info("[MCGE] 加档 " + uuid + " <- " + cause));
    }

    /** D040：网络线程零 Bukkit 调用；bypass 在主线程 Bukkit 事件侧另行判断。 */
    @Override
    public PlayerSession resolve(Object user, UUID uuid) {
        return uuid == null ? null : registry.bindUser(user, uuid);
    }

    public void onLogout(UUID uuid, Object user) { registry.remove(uuid, user); }

    /** 主线程事件用：按 UUID 现取会话，真 OP 免检。 */
    public void onBukkitEvent(UUID uuid, Observation o) {
        PlayerSession s = registry.byUuid(uuid);
        if (s != null && !s.isExempt()) onObservationMain(s, o);
    }

    /**
     * 主线程每秒同步权限态（网络线程零 Bukkit 调用）：
     * 真 OP(服主) → 完全免检；LP admin 权限组 → 阈值收紧 + 独立审计日志；其余照常。
     * 动态重算可覆盖中途 /op /deop 与 LP 组变更。
     */
    public void syncPrivileges() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            PlayerSession s = registry.byUuid(p.getUniqueId());
            if (s == null) continue;
            boolean op = p.isOp();
            s.exempt(op);
            s.adminTight(!op && p.hasPermission("mcge.admin"));
            // D049：速度药水每级 +20% 移速（原版 vanilla 修饰）。
            // 只放宽位移类判据，不影响 Reach/KillAura/AC 等输入类检测。
            double scale = 1.0;
            boolean verticalExempt = false;
            for (org.bukkit.potion.PotionEffect e : p.getActivePotionEffects()) {
                org.bukkit.potion.PotionEffectType t = e.getType();
                if (t.equals(org.bukkit.potion.PotionEffectType.SPEED)) {
                    scale = Math.max(scale, 1.0 + 0.2 * (e.getAmplifier() + 1));
                } else if (t.equals(org.bukkit.potion.PotionEffectType.SLOW_FALLING)
                        || t.equals(org.bukkit.potion.PotionEffectType.LEVITATION)) {
                    verticalExempt = true;
                }
            }
            if (p.getAllowFlight() || p.isFlying()
                    || p.getGameMode() == org.bukkit.GameMode.CREATIVE
                    || p.getGameMode() == org.bukkit.GameMode.SPECTATOR) verticalExempt = true;
            s.movementScale(scale);
            s.verticalExempt(verticalExempt);
            // D051：鞘翅滑翔状态每秒兜底同步（事件会即时同步，这里防漏）
            s.setGliding(p.isGliding(), System.currentTimeMillis());
            // D052：头顶实心方块（顶头跑跳时客户端 dy 被截断，不是 Fly 挂）
            s.headBlocked(headBlocked(p));
            // D050：只按材质名判断，不引用可能随版本变动的具体枚举常量
            boolean spear = holdsSpear(p.getInventory().getItemInMainHand())
                    || holdsSpear(p.getInventory().getItemInOffHand());
            s.spearHeld(spear);
            // 按住右键蓄力(charge)期间持续刷新窗口，避免长按中的 NoSlow 误报
            if (spear && p.isHandRaised()) s.noteSpearAction(System.currentTimeMillis());
        }
    }

    /** D052：眼位上方与头顶格是否有实心方块；PlayerMoveEvent 也会即时调用。 */
    static boolean headBlocked(Player p) {
        org.bukkit.Location l = p.getLocation();
        return l.clone().add(0, 1.8, 0).getBlock().getType().isSolid()
                || l.clone().add(0, 2.0, 0).getBlock().getType().isSolid()
                || p.getEyeLocation().add(0, 0.3, 0).getBlock().getType().isSolid();
    }

    public void onHeadBlocked(UUID uuid, boolean v) {
        PlayerSession s = registry.byUuid(uuid);
        if (s != null) s.headBlocked(v);
    }

    /** D052：风弹等合法瞬时冲量。 */
    public void onImpulse(UUID uuid) {
        PlayerSession s = registry.byUuid(uuid);
        if (s != null) s.noteImpulse(System.currentTimeMillis());
    }

    private static boolean holdsSpear(org.bukkit.inventory.ItemStack it) {
        return it != null && it.getType().name().contains("SPEAR");
    }

    /** D051：EntityToggleGlideEvent 即时同步滑翔开关，比每秒同步更快。 */
    public void onGlideToggle(UUID uuid, boolean gliding) {
        PlayerSession s = registry.byUuid(uuid);
        if (s != null) s.setGliding(gliding, System.currentTimeMillis());
    }

    /** 主线程攻击事件：即时刷新矛窗口，确保同一 evaluate 里 Reach 放宽生效。 */
    public void onSpearAction(UUID uuid) {
        PlayerSession s = registry.byUuid(uuid);
        if (s != null && s.isSpearHeld()) s.noteSpearAction(System.currentTimeMillis());
    }

    // ---------------- 检测入口 ----------------

    @Override
    public boolean onObservation(PlayerSession s, Observation o) {
        List<Finding> fs = suite.evaluate(s, o);
        if (fs.isEmpty()) return false;
        boolean cancel = false;
        for (Finding f : fs) if (f.verdict == Verdict.CANCEL) cancel = true;
        // 结论排到主线程执行（踢/封/日志/广播都不在网络线程）
        Bukkit.getScheduler().runTask(plugin, () -> applyFindings(s, fs));
        return cancel;
    }

    @Override
    public void onObservationMain(PlayerSession s, Observation o) {
        List<Finding> fs = suite.evaluate(s, o);
        if (!fs.isEmpty()) applyFindings(s, fs);
    }

    /** 主线程：渲染 → 判罚 → 告警 → 管理员通报。 */
    private void applyFindings(PlayerSession s, List<Finding> fs) {
        for (Finding f : fs) {
            if (f.verdict == Verdict.CANCEL) continue;
            findingsTotal++;
            if (f.verdict == Verdict.HARD) hardTotal++;
            renderer.note(s, f.checkId);
            PunishmentAction a = chain.onVerdict(s, f.verdict, f.checkId, now());
            String code = chain.lastCase(s.uuid());
            String name = playerName(s.uuid());
            // LP admin 组：低等级(SOFT)结论也落独立审计日志，供服主事后查管理号行为
            if (s.isAdminTight()) writeAdminAudit(s, f, a, code, name);
            if (!allowLog(s.uuid(), f.checkId, a)) continue;

            String tag = a == PunishmentAction.BAN ? "封禁" : a == PunishmentAction.KICK ? "踢出"
                    : a == PunishmentAction.SETBACK ? "回拉" : "警告";
            // D048：SOFT 不产生新案件，别挂上一次 HARD 的旧短码，避免看起来像「一直在封」
            boolean showCode = f.verdict == Verdict.HARD && !code.isEmpty();
            String line = "[MCGE] " + tag + " " + name + " <- " + f.checkId
                    + " / " + f.verdict + " / " + f.detail
                    + (showCode ? " / 案件 #" + code : "");
            if (a == PunishmentAction.BAN || a == PunishmentAction.KICK) plugin.getLogger().severe(line);
            else plugin.getLogger().warning(line);
            broadcast(line);
        }
    }

    /** 独立审计文件 mcge-admin-audit.log：不混入常规广播/控制台，不受日志限流影响。 */
    private void writeAdminAudit(PlayerSession s, Finding f, PunishmentAction a,
                                 String code, String name) {
        String line = java.time.LocalDateTime.now()
                + " | " + name + " | " + s.tier() + " | " + f.checkId
                + " | " + f.verdict + " | " + f.detail + " | 动作=" + a
                + (code.isEmpty() ? "" : " | 案件 #" + code);
        synchronized (auditLock) {
            try (java.io.FileWriter w = new java.io.FileWriter(adminAuditFile, true)) {
                w.write(line + "\n");
            } catch (Throwable ignored) { /* 审计失败不影响判罚链 */ }
        }
    }

    private boolean allowLog(UUID uuid, String checkId, PunishmentAction a) {
        long gap = (a == PunishmentAction.BAN || a == PunishmentAction.KICK) ? 0 : 1000L;
        long t = now();
        String k = uuid + "|" + checkId;
        Long last = lastLog.get(k);
        if (gap > 0 && last != null && t - last < gap) return false;
        lastLog.put(k, t);
        if (lastLog.size() > 4096) lastLog.clear();
        return true;
    }

    private void broadcast(String line) {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.hasPermission("mcge.admin")) p.sendMessage(line);
        }
    }

    private String playerName(UUID uuid) {
        Player p = Bukkit.getPlayer(uuid);
        return p != null ? p.getName() : uuid.toString().substring(0, 8);
    }

    public long findingsTotal() { return findingsTotal; }
    public long hardTotal() { return hardTotal; }

    /** /report 入口：冷却/去重/权重通过后撤销信誉，走最高检测（D015）；返回精确决策供命令层提示。 */
    public DefaultReportScheduler.Decision report(UUID reporter, UUID target, int weight) {
        PlayerSession exemptTarget = registry.byUuid(target);
        if (exemptTarget != null && exemptTarget.isExempt()) {
            return new DefaultReportScheduler.Decision(false, DefaultReportScheduler.Reason.EXEMPT, 0);
        }
        DefaultReportScheduler.Decision d = reportScheduler.evaluate(reporter, target, weight, now());
        if (d.accepted()) {
            PlayerSession s = registry.byUuid(target);
            if (s != null) {
                attestation.escalate(s, EscalationCause.REPORT);
                plugin.getLogger().info("[MCGE] 举报加档 " + playerName(reporter) + " -> " + playerName(target)
                        + "（最高检测：全量 check + 阈值收紧 + 帧历史 120）");
            }
        }
        return d;
    }

    /** 兼容旧调用；SOFT 不进踢计数，HARD 走处罚链。 */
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
