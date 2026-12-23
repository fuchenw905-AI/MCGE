package io.mcge.bukkit;

import io.mcge.adapter.packetevents.McgePacketListener;
import io.mcge.adapter.packetevents.PacketEventsAdapter;
import io.mcge.config.McgeConfig;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.logging.Level;

/**
 * MCGE 服务端插件入口。
 *
 * 采用官方建议的**非 bundling** 模式：PacketEvents 2.11.0 Spigot 版作为独立前置插件
 * 装在 plugins/，本插件只注册监听器，不调用 setAPI/load/init（避免版本冲突）。
 * 依赖见 plugin.yml 的 depend: [PacketEvents]。
 */
public final class McgePlugin extends JavaPlugin implements Listener {

    private McgeConfig cfg;
    private McgeDispatch dispatch;
    private McgePacketListener listener;
    private PacketEventsAdapter adapter;

    @Override
    public void onLoad() {
        cfg = McgeConfigLoader.load(this);
        if (!cfg.attest().enabled()) getLogger().info("[MCGE] 信誉层已关闭（attest.enabled=false）");

        dispatch = new McgeDispatch(cfg, this, System::currentTimeMillis);
        listener = new McgePacketListener(cfg, dispatch.firewall(), dispatch.attestation(),
                dispatch.attestationDispatch(), dispatch);
        adapter = new PacketEventsAdapter(listener);
    }

    /** Paper 按加载顺序 enable 插件，依赖插件可能晚于本插件就绪；延迟重试而不是立刻停用。 */
    private static final int MAX_REGISTER_RETRY = 20;

    @Override
    public void onEnable() {
        tryRegister(0);
    }

    private void tryRegister(int attempt) {
        if (Bukkit.getPluginManager().isPluginEnabled("packetevents")) {
            try {
                // 注册 PE 监听器（NORMAL 优先级，已核验）
                adapter.register();
                adapter.configureSettings();

                McgeCommand command = new McgeCommand(this, dispatch, listener);
                // JavaPlugin#getCommand(String) 才是插件自身命令的取法；
                // getPluginCommand 属于 Server/Bukkit，不在 JavaPlugin 上（Paper 1.21.11 编译实测）。
                org.bukkit.command.PluginCommand mcge = getCommand("mcge");
                org.bukkit.command.PluginCommand report = getCommand("report");
                if (mcge != null) mcge.setExecutor(command);
                if (report != null) report.setExecutor(command);
                Bukkit.getPluginManager().registerEvents(this, this);

                // 每秒 tick：ESCALATED 冷却 / 举报去重清理
                Bukkit.getScheduler().runTaskTimer(this, dispatch::tick, 20L, 20L);

                getLogger().info("[MCGE] 2.0.0 已启用 / 灰度=" + dispatch.chain().stage()
                        + " / 通道=" + cfg.attest().channel()
                        + " / 协议=" + cfg.attest().protocolVersion());
            } catch (Throwable t) {
                getLogger().log(Level.SEVERE, "[MCGE] 注册 PacketEvents 监听器失败，插件停用", t);
                Bukkit.getPluginManager().disablePlugin(this);
            }
            return;
        }
        if (attempt >= MAX_REGISTER_RETRY) {
            getLogger().severe("[MCGE] PacketEvents 2.11.0 Spigot 未启用，插件停用");
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }
        Bukkit.getScheduler().runTaskLater(this, () -> tryRegister(attempt + 1), 1L);
    }

    @Override
    public void onDisable() {
        Bukkit.getScheduler().cancelTasks(this);
        // PE 监听器随插件停用由 PE 自身生命周期回收；不猜测未核验的 unregister 重载。
        getLogger().info("[MCGE] 已停用");
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        // PE User 对象由监听器内部 map 持有；退出时清 Bukkit 侧会话，
        // listener 侧 user map 由 PE 的 UserDisconnect 语义惰性回收。
        dispatch.onLogout(e.getPlayer().getUniqueId(), null);
    }

    public McgeDispatch dispatch() { return dispatch; }
    public McgeConfig config() { return cfg; }
    public McgePacketListener listener() { return listener; }
}
