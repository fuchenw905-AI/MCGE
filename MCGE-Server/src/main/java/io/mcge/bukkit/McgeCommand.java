package io.mcge.bukkit;

import io.mcge.core.PlayerSession;
import io.mcge.verdict.GrayStage;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.UUID;

/** /mcge 与 /report。命令只改调度状态，不做世界层计算（D005）。 */
public final class McgeCommand implements CommandExecutor {

    private final McgePlugin plugin;
    private final McgeDispatch dispatch;

    public McgeCommand(McgePlugin plugin, McgeDispatch dispatch) {
        this.plugin = plugin;
        this.dispatch = dispatch;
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
            boolean ok = dispatch.report(((Player) sender).getUniqueId(), target.getUniqueId(), weight);
            sender.sendMessage(ok ? "[MCGE] 已提交举报，目标进入最高检测" : "[MCGE] 举报过于频繁或权重不足");
            return true;
        }

        // /mcge
        if (!sender.hasPermission("mcge.admin")) { sender.sendMessage("无权限"); return true; }
        if (args.length == 0) { usage(sender); return true; }

        switch (args[0].toLowerCase()) {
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
                        + " 帧=" + s.frames().size() + "/" + s.frameCapacity());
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

    /** 举报者权重：默认 1；接 LuckPerms 时由适配层按组覆盖，防刷对手（D015）。 */
    private int reportWeight(Player p) {
        if (p.hasPermission("mcge.report.weight.3")) return 3;
        if (p.hasPermission("mcge.report.weight.2")) return 2;
        return 1;
    }

    private void usage(CommandSender s) {
        s.sendMessage("[MCGE] /mcge case <短码> | /mcge vl <玩家> | /mcge gray <A|B|C|D> | /mcge reload | /mcge rollback <分钟>");
    }
}
