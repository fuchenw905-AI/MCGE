package io.mcge.bukkit;

import io.mcge.config.McgeConfig;
import io.mcge.config.TierProfile;
import io.mcge.verdict.GrayStage;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;

/** 把 config.yml 解析成纯 POJO McgeConfig；抽象层不碰 SnakeYAML/Bukkit。 */
public final class McgeConfigLoader {

    private McgeConfigLoader() {}

    public static McgeConfig load(JavaPlugin plugin) {
        plugin.saveDefaultConfig();
        FileConfiguration y = plugin.getConfig();

        McgeConfig.AttestCfg attest = new McgeConfig.AttestCfg(
                y.getBoolean("attest.enabled", true),
                y.getString("attest.channel", "mcge:attest"),
                y.getInt("attest.protocolVersion", 774),
                y.getInt("attest.version", 1),
                y.getInt("attest.timeoutConfigMs", 3000),
                y.getInt("attest.timeoutTotalMs", 5000),
                y.getStringList("attest.allowedModVersions").isEmpty()
                        ? List.of("1.0.0") : y.getStringList("attest.allowedModVersions"),
                y.getString("attest.secret", "<构建时注入>"));

        McgeConfig.FirewallCfg fw = new McgeConfig.FirewallCfg(
                y.getInt("firewall.maxRawBytes", 2_097_152),
                y.getInt("firewall.maxNbtDepth", 64),
                y.getInt("firewall.maxStringLen", 32_767),
                y.getInt("firewall.ppsBreaker", 1500),
                y.getLong("firewall.nbtBytesPerSecond", 8_388_608L));

        McgeConfig.ReportCfg rep = new McgeConfig.ReportCfg(
                y.getLong("report.cooldownMs", 60_000L),
                y.getLong("report.dedupMs", 600_000L),
                y.getInt("report.minWeight", 1));

        McgeConfig.BanCfg ban = new McgeConfig.BanCfg(
                y.getInt("ban.kicksBeforeBan", 5),
                y.getInt("ban.bansPerKickWindow", 3),
                y.getLong("ban.kickWindowMs", 604_800_000L),
                y.getString("ban.reasonLine2", "申诉请附封禁界面截图(离封禁不超20秒)及案件号 {code} / 申诉交流群QQ:630601224"),
                y.getString("ban.reasonLine3", "优化反作弊是一个漫长的过程 请积极配合"));

        McgeConfig.DetectCfg det = new McgeConfig.DetectCfg(
                y.getLong("detect.graceMs", 15_000L),
                y.getInt("detect.freezeFrames", 20),
                y.getLong("detect.recentMotionMs", 4_000L));

        return new McgeConfig(attest, fw, rep, ban, det,
                profile(y, "tiers.verified", 3000, 5, 20, 0, 0),
                profile(y, "tiers.standard", 1500, 1, 40, 0, 0),
                profile(y, "tiers.escalated", 750, 1, 120, 60_000L, 30_000L));
    }

    private static TierProfile profile(FileConfiguration y, String base,
                                       int tx, int sample, int frames, long hold, long silence) {
        return new TierProfile(
                y.getInt(base + ".transactionMs", tx),
                y.getInt(base + ".expensiveSample", sample),
                y.getInt(base + ".frames", frames),
                y.getLong(base + ".minHoldMs", hold),
                y.getLong(base + ".silenceMs", silence));
    }

    public static GrayStage grayStage(JavaPlugin plugin) {
        String s = plugin.getConfig().getString("gray.stage", "A");
        try { return GrayStage.valueOf(s.trim().toUpperCase()); }
        catch (IllegalArgumentException e) { return GrayStage.A; }
    }

    public static void setGrayStage(JavaPlugin plugin, GrayStage g) {
        plugin.getConfig().set("gray.stage", g.name());
        plugin.saveConfig();
    }
}
