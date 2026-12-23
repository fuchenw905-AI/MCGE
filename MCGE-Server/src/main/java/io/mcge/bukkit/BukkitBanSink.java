package io.mcge.bukkit;

import io.mcge.core.PlayerSession;
import io.mcge.verdict.BanSink;
import org.bukkit.BanList;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.Date;

/**
 * 实际踢/封动作（主线程执行）。
 * ban 走 **Bukkit BanList API** 直接写 `source=MCGE` 与三行 `\n` reason（D007），
 * **不拼字符串 dispatch /ban**；kick 用 kickPlayer 传纯文本（原版无颜色码）。
 */
public final class BukkitBanSink implements BanSink {

    @Override
    public void kick(PlayerSession s, String reason) {
        Player p = Bukkit.getPlayer(s.uuid());
        if (p != null && p.isOnline()) p.kickPlayer(reason);
    }

    @Override
    public void ban(PlayerSession s, String reason) {
        String name = Bukkit.getOfflinePlayer(s.uuid()).getName();
        if (name == null) return;
        Bukkit.getBanList(BanList.Type.NAME).addBan(name, reason, (Date) null, "MCGE");
        Player p = Bukkit.getPlayer(name);
        if (p != null && p.isOnline()) p.kickPlayer(reason);
    }
}
