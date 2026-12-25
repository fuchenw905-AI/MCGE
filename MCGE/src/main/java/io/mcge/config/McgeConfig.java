package io.mcge.config;

import io.mcge.reputation.ReputationTier;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 纯 POJO 配置，零外部依赖。
 * B4 的 Bukkit 适配层解析 config.yml 后填充本对象；抽象层不读文件、不碰 SnakeYAML。
 * defaults() 的数值必须与 src/main/resources/config.yml 完全一致（由静态自检保证）。
 */
public final class McgeConfig {

    public static final class AttestCfg {
        private final boolean enabled;
        private final String channel;
        private final int protocolVersion;
        private final int version;
        private final int timeoutConfigMs;
        private final int timeoutTotalMs;
        private final List<String> allowedModVersions;
        private final String secret;

        public AttestCfg(boolean enabled, String channel, int protocolVersion, int version,
                         int timeoutConfigMs, int timeoutTotalMs,
                         List<String> allowedModVersions, String secret) {
            this.enabled = enabled;
            this.channel = channel;
            this.protocolVersion = protocolVersion;
            this.version = version;
            this.timeoutConfigMs = timeoutConfigMs;
            this.timeoutTotalMs = timeoutTotalMs;
            this.allowedModVersions = Collections.unmodifiableList(allowedModVersions);
            this.secret = secret;
        }
        public boolean enabled() { return enabled; }
        public String channel() { return channel; }
        public int protocolVersion() { return protocolVersion; }
        public int version() { return version; }
        public int timeoutConfigMs() { return timeoutConfigMs; }
        public int timeoutTotalMs() { return timeoutTotalMs; }
        public List<String> allowedModVersions() { return allowedModVersions; }
        public String secret() { return secret; }
    }

    /** L0 防火墙阈值，与 config.yml 的 firewall.* 对齐（B3）。 */
    public static final class FirewallCfg {
        private final int maxRawBytes;
        private final int maxNbtDepth;
        private final int maxStringLen;
        private final int ppsBreaker;
        private final long nbtBytesPerSecond;

        public FirewallCfg(int maxRawBytes, int maxNbtDepth, int maxStringLen,
                           int ppsBreaker, long nbtBytesPerSecond) {
            this.maxRawBytes = maxRawBytes;
            this.maxNbtDepth = maxNbtDepth;
            this.maxStringLen = maxStringLen;
            this.ppsBreaker = ppsBreaker;
            this.nbtBytesPerSecond = nbtBytesPerSecond;
        }
        public int maxRawBytes() { return maxRawBytes; }
        public int maxNbtDepth() { return maxNbtDepth; }
        public int maxStringLen() { return maxStringLen; }
        public int ppsBreaker() { return ppsBreaker; }
        public long nbtBytesPerSecond() { return nbtBytesPerSecond; }
    }

    /** /report 冷却、去重、权重（B4，D015）。 */
    public static final class ReportCfg {
        private final long cooldownMs;
        private final long dedupMs;
        private final int minWeight;

        public ReportCfg(long cooldownMs, long dedupMs, int minWeight) {
            this.cooldownMs = cooldownMs;
            this.dedupMs = dedupMs;
            this.minWeight = minWeight;
        }
        public long cooldownMs() { return cooldownMs; }
        public long dedupMs() { return dedupMs; }
        public int minWeight() { return minWeight; }
    }

    /** 处罚链与三行 reason（B4，D006/D007）。 */
    public static final class BanCfg {
        private final int kicksBeforeBan;
        private final int bansPerKickWindow;
        private final long kickWindowMs;
        private final String reasonLine2;
        private final String reasonLine3;

        public BanCfg(int kicksBeforeBan, int bansPerKickWindow, long kickWindowMs,
                      String reasonLine2, String reasonLine3) {
            this.kicksBeforeBan = kicksBeforeBan;
            this.bansPerKickWindow = bansPerKickWindow;
            this.kickWindowMs = kickWindowMs;
            this.reasonLine2 = reasonLine2;
            this.reasonLine3 = reasonLine3;
        }
        public int kicksBeforeBan() { return kicksBeforeBan; }
        public int bansPerKickWindow() { return bansPerKickWindow; }
        public long kickWindowMs() { return kickWindowMs; }
        public String reasonLine2() { return reasonLine2; }
        public String reasonLine3() { return reasonLine3; }
    }

    /** D046：登录插件「未登录冻结」/入服宽限，避免把冻结状态判成飞行挂。 */
    public static final class DetectCfg {
        private final long graceMs;
        private final int freezeFrames;
        private final long recentMotionMs;
        public DetectCfg(long graceMs, int freezeFrames, long recentMotionMs) {
            this.graceMs = graceMs; this.freezeFrames = freezeFrames; this.recentMotionMs = recentMotionMs;
        }
        public long graceMs() { return graceMs; }
        public int freezeFrames() { return freezeFrames; }
        public long recentMotionMs() { return recentMotionMs; }
    }

    private final AttestCfg attest;
    private final FirewallCfg firewall;
    private final ReportCfg report;
    private final BanCfg ban;
    private final DetectCfg detect;
    private final TierProfile verified;
    private final TierProfile standard;
    private final TierProfile escalated;

    public McgeConfig(AttestCfg attest, FirewallCfg firewall, ReportCfg report, BanCfg ban,
                      DetectCfg detect, TierProfile verified, TierProfile standard, TierProfile escalated) {
        this.attest = attest;
        this.firewall = firewall;
        this.report = report;
        this.ban = ban;
        this.detect = detect;
        this.verified = verified;
        this.standard = standard;
        this.escalated = escalated;
    }

    public AttestCfg attest() { return attest; }
    public FirewallCfg firewall() { return firewall; }
    public ReportCfg report() { return report; }
    public BanCfg ban() { return ban; }
    public DetectCfg detect() { return detect; }

    public TierProfile verified() { return verified; }
    public TierProfile standard() { return standard; }
    public TierProfile escalated() { return escalated; }

    public TierProfile profile(ReputationTier t) {
        switch (t) {
            case VERIFIED: return verified;
            case ESCALATED: return escalated;
            case STANDARD: default: return standard;
        }
    }

    /** 与 config.yml 逐项对齐的默认实例。 */
    public static McgeConfig defaults() {
        AttestCfg a = new AttestCfg(
                true, "mcge:attest", 774, 1,
                3000, 5000,
                Arrays.asList("1.0.0"),
                "<构建时注入>");
        return new McgeConfig(
                a,
                new FirewallCfg(2_097_152, 64, 32_767, 1500, 8_388_608L),
                new ReportCfg(60_000L, 600_000L, 1),
                new BanCfg(5, 3, 7L * 24 * 3600 * 1000,
                        "申诉请附封禁界面截图(离封禁不超20秒)及案件号 {code}",
                        "优化反作弊是一个漫长的过程 请积极配合"),
                new DetectCfg(15_000L, 20, 4_000L),
                new TierProfile(3000, 5, 20, 0, 0),
                new TierProfile(1500, 1, 40, 0, 0),
                new TierProfile(750, 1, 120, 60000, 30000));
    }
}
