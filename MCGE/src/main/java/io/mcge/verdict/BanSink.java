package io.mcge.verdict;

import io.mcge.core.PlayerSession;

/**
 * 实际踢/封动作的执行边界。Bukkit 适配层实现：
 * kick → Player.kick(Component)；ban → Bukkit.getBanList(Type.NAME).addBan(...)
 * 写 source=MCGE 与三行 reason 的 \n（D007），**不拼字符串 dispatch /ban**。
 * 抽象层只调用接口，便于灰度阶段单测「不真的踢人」。
 */
public interface BanSink {
    void kick(PlayerSession s, String reason);
    void ban(PlayerSession s, String reason);
}
