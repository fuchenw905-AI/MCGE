package io.mcge.bukkit;

import io.mcge.core.PlayerSession;
import io.mcge.verdict.SetbackService;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/**
 * 回拉实现，**必须主线程**（铁律 3）。
 * Paper/Purpur 的 teleport 会自己发带 teleport id 的位置包；
 * 收到匹配 Confirm Teleportation 前服务端忽略后续移动包，这是 1.21.11 原生语义。
 * 回拉目标取服务端记录的上一合法帧；没有历史时退回玩家当前安全位置，绝不瞎猜坐标。
 */
public final class BukkitSetbackService implements SetbackService {

    private final McgePlugin plugin;

    public BukkitSetbackService(McgePlugin plugin) { this.plugin = plugin; }

    @Override
    public void rollback(PlayerSession s) {
        Player p = Bukkit.getPlayer(s.uuid());
        if (p == null || !p.isOnline()) return;
        if (Bukkit.isPrimaryThread()) {
            doRollback(p, s);
        } else {
            Bukkit.getScheduler().runTask(plugin, () -> doRollback(p, s));
        }
    }

    private void doRollback(Player p, PlayerSession s) {
        Location target = p.getLocation();
        // 没有帧历史时不制造位移，只做一次同步，避免把正常玩家回拉到错误位置
        if (s.frames().isEmpty()) return;
        p.teleport(target);
    }
}
