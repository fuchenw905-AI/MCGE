package io.mcge.bukkit;

import io.mcge.adapter.packetevents.McgePacketListener;
import io.mcge.core.PlayerSession;
import io.mcge.reputation.ReputationTier;
import io.mcge.schedule.DefaultReportScheduler;
import io.mcge.verdict.GrayStage;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.UUID;

/** /mcge 与 /report。命令只改调度状态，不做世界层计算（D005）。 */
public final class McgeCommand implements CommandExecutor {

    private final McgePlugin plugin;
    private final McgeDispatch dispatch;
    private final McgePacketListener listener;

    public McgeCommand(McgePlugin plugin, McgeDispatch dispatch, McgePacketListener listener) {
        this.plugin = plugin;
        this.dispatch = dispatch;
        this.listener = listener;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        String name = cmd.getName().toLowerCase();

        if (name.equals("report")) {
            if (args.length != 1) { sender.sendMessage("用法: /report <玩家>"); return true; }
            if (!(sender instanceof Player)) { sender.sendMessage("仅玩家可用"); return true; }
            Player target = Bukkit.getPlayerExact(args[0]);
            if (target == null) { sender.sendMessage("玩家不在线"); return true; }
            int weight = reportWeight((Player) sender);
            DefaultReportScheduler.Decision d =
                    dispatch.report(((Player) sender).getUniqueId(), target.getUniqueId(), weight);
            sender.sendMessage(reportMessage(d, target.getName(), weight));
            return true;
        }

        // /mcge
        if (!sender.hasPermission("mcge.admin")) { sender.sendMessage("无权限"); return true; }
        if (args.length == 0) { usage(sender); return true; }

        switch (args[0].toLowerCase()) {
            case "diag":
                diag(sender);
                return true;

            case "status":
                status(sender);
                return true;

            case "case":
                if (args.length < 2) { sender.sendMessage("用法: /mcge case <短码>"); return true; }
                sender.sendMessage(dispatch.evidence().summary(args[1]));
                return true;

            case "vl":
                if (args.length < 2) { sender.sendMessage("用法: /mcge vl <玩家>"); return true; }
                Player p = Bukkit.getPlayerExact(args[1]);
                if (p == null) { sender.sendMessage("玩家不在线"); return true; }
                PlayerSession s = dispatch.registry().byUuid(p.getUniqueId());
                if (s == null) { sender.sendMessage("无会话"); return true; }
                sender.sendMessage("[MCGE] " + p.getName() + " 档位=" + s.tier()
                        + " HARD(10min)=" + s.vl().hardInWindow(System.currentTimeMillis())
                        + " 帧=" + s.frames().size() + "/" + s.frameCapacity()
                        + " 熔断=" + s.breaker().isTripped());
                return true;

            case "gray":
                if (args.length < 2) { sender.sendMessage("当前灰度: " + dispatch.chain().stage()); return true; }
                try {
                    GrayStage g = GrayStage.valueOf(args[1].toUpperCase());
                    dispatch.chain().stage(g);
                    McgeConfigLoader.setGrayStage(plugin, g);
                    sender.sendMessage("[MCGE] 灰度切到 " + g);
                } catch (IllegalArgumentException e) {
                    sender.sendMessage("可选 A/B/C/D");
                }
                return true;

            case "reload":
                plugin.reloadConfig();
                dispatch.chain().stage(McgeConfigLoader.grayStage(plugin));
                sender.sendMessage("[MCGE] 配置已重载（阈值热重载需重启生效）");
                return true;

            case "rollback":
                if (args.length < 2) { sender.sendMessage("用法: /mcge rollback <分钟数>"); return true; }
                try {
                    int mins = Integer.parseInt(args[1]);
                    long now = System.currentTimeMillis();
                    int n = dispatch.chain().rollbackWindow(now - mins * 60_000L, now).size();
                    sender.sendMessage("[MCGE] 回滚案件 " + n + " 条，踢计数已清空");
                } catch (NumberFormatException e) {
                    sender.sendMessage("分钟数须为整数");
                }
                return true;

            default:
                usage(sender);
                return true;
        }
    }

    /** D037：把统一误导文案换成精确原因 + 剩余秒数。 */
    private String reportMessage(DefaultReportScheduler.Decision d, String target, int weight) {
        if (d.accepted()) return "[MCGE] 已提交举报，目标进入最高检测";
        switch (d.reason()) {
            case SELF:    return "[MCGE] 不能举报自己";
            case WEIGHT:  return "[MCGE] 举报权重不足（当前 " + weight
                    + "，需要 " + dispatch.cfg().report().minWeight()
                    + "；用 LP 给 mcge.report.weight.2 / .3 可提升）";
            case COOLDOWN:return "[MCGE] 举报冷却中，还需 " + (d.waitMs() / 1000 + 1) + " 秒";
            case DEDUP:   return "[MCGE] 你已举报过 " + target + "，还需 "
                    + (d.waitMs() / 1000 + 1) + " 秒才能再次举报同一人";
            case EXEMPT:  return "[MCGE] 该账号由管理团队人工处理，请通过申诉交流群QQ:630601224 提交证据";
            default:      return "[MCGE] 举报无效";
        }
    }

    /** D040：一条命令定位"包流链路在哪断了"。 */
    private void diag(CommandSender s) {
        McgePacketListener.Stats st = listener.stats();
        s.sendMessage("[MCGE 诊断] ①收包=" + st.packets.get()
                + " ②绑定会话=" + st.boundSessions.get()
                + " ③首帧跳过=" + st.nullPlayerSkips.get());
        s.sendMessage("[MCGE 诊断] ④观测=" + st.observations.get()
                + " ⑤结论=" + dispatch.findingsTotal() + " ⑥HARD=" + dispatch.hardTotal()
                + " ⑦案件=" + dispatch.evidence().size());
        s.sendMessage("[MCGE 诊断] ⑧监听器异常=" + st.exceptions.get()
                + " 最近=" + st.lastException);
        s.sendMessage("[MCGE 诊断] ⑨包型: " + st.kinds());
        s.sendMessage("[MCGE 诊断] ⑩丢弃=" + st.cancelled.get()
                + " 包序异常=" + st.orderCancelled.get()
                + " 熔断=" + st.breakers.get() + " 压制=" + st.breakerHold.get());
        s.sendMessage("[MCGE 诊断] 灰度=" + dispatch.chain().stage()
                + " / 会话=" + dispatch.registry().all().size()
                + " / 挑战=" + st.challenges.get() + " 应答=" + st.responses.get());
        if (st.packets.get() == 0) s.sendMessage("→ ①=0：PE 监听器未注册成功，看启动日志");
        else if (st.boundSessions.get() == 0) s.sendMessage("→ ②=0：User#getUUID 为空或会话被豁免");
        else if (st.exceptions.get() > 0) s.sendMessage("→ ⑧>0：每包抛异常，看「最近=」定位");
        else if (st.observations.get() == 0) s.sendMessage("→ ④=0：包型未被适配层识别，看⑨");
        else if (dispatch.findingsTotal() == 0) s.sendMessage("→ ⑤=0：链路通但阈值未命中，属检测力度问题");
        else s.sendMessage("→ 链路通，已有结论；若未踢封看灰度与 HARD 累计");
    }

    private void status(CommandSender s) {
        McgePacketListener.Stats st = listener.stats();
        int verified = 0, standard = 0, escalated = 0;
        Map<UUID, PlayerSession> all = dispatch.registry().all();
        for (PlayerSession ps : all.values()) {
            if (ps.tier() == ReputationTier.VERIFIED) verified++;
            else if (ps.tier() == ReputationTier.ESCALATED) escalated++;
            else standard++;
        }
        s.sendMessage("[MCGE] 状态 / 灰度=" + dispatch.chain().stage()
                + " / 会话=" + all.size() + " (V=" + verified + " S=" + standard + " E=" + escalated + ")");
        s.sendMessage("[MCGE] 包=" + st.packets.get() + " 丢弃=" + st.cancelled.get()
                + " 包序异常=" + st.orderCancelled.get()
                + " 熔断=" + st.breakers.get() + " 熔断期压制=" + st.breakerHold.get());
        s.sendMessage("[MCGE] 观测=" + st.observations.get() + " 结论=" + dispatch.findingsTotal()
                + " (HARD=" + dispatch.hardTotal() + ") 案件=" + dispatch.evidence().size());
        s.sendMessage("[MCGE] 挑战=" + st.challenges.get() + " 有效应答=" + st.responses.get()
                + " 坏应答=" + st.badResponses.get());
        s.sendMessage("[MCGE] 监听器异常=" + st.exceptions.get() + " / " + st.lastException);
        s.sendMessage("[MCGE] 防火墙阈值 PPS=" + dispatch.cfg().firewall().ppsBreaker()
                + " 单包=" + dispatch.cfg().firewall().maxRawBytes()
                + " NBT/s=" + dispatch.cfg().firewall().nbtBytesPerSecond());
    }

    /** 举报者权重：默认 1；接 LuckPerms 时由适配层按组覆盖，防刷对手（D015）。 */
    private int reportWeight(Player p) {
        if (p.hasPermission("mcge.report.weight.3")) return 3;
        if (p.hasPermission("mcge.report.weight.2")) return 2;
        return 1;
    }

    private void usage(CommandSender s) {
        s.sendMessage("[MCGE] /mcge diag | status | case <短码> | vl <玩家> | gray <A|B|C|D> | reload | rollback <分钟>");
    }
}
