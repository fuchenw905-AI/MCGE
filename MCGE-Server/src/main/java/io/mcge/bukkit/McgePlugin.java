package io.mcge.bukkit;

import io.mcge.adapter.packetevents.McgePacketListener;
import io.mcge.adapter.packetevents.PacketEventsAdapter;
import io.mcge.check.Observation;
import io.mcge.config.McgeConfig;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.logging.Level;

/**
 * MCGE 服务端插件入口。
 * 非 bundling 模式：PacketEvents 2.11.0 Spigot 作为独立前置，本插件只注册监听器。
 *
 * B7：网络层检测 + 主线程世界层检测双路并入处罚链。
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
        // dispatch 同时是 SessionResolver 与 CheckSink
        listener = new McgePacketListener(cfg, dispatch.firewall(), dispatch.attestation(),
                dispatch.attestationDispatch(), dispatch, dispatch,
                msg -> getLogger().warning(msg));
        adapter = new PacketEventsAdapter(listener);
    }

    private static final int MAX_REGISTER_RETRY = 20;

    @Override
    public void onEnable() {
        tryRegister(0);
    }

    private void tryRegister(int attempt) {
        if (Bukkit.getPluginManager().isPluginEnabled("packetevents")) {
            try {
                adapter.register();
                adapter.configureSettings();

                McgeCommand command = new McgeCommand(this, dispatch, listener);
                org.bukkit.command.PluginCommand mcge = getCommand("mcge");
                org.bukkit.command.PluginCommand report = getCommand("report");
                if (mcge != null) mcge.setExecutor(command);
                if (report != null) report.setExecutor(command);
                Bukkit.getPluginManager().registerEvents(this, this);

                Bukkit.getScheduler().runTaskTimer(this, () -> {
                    dispatch.tick();
                    dispatch.syncPrivileges();
                }, 20L, 20L);

                getLogger().info("[MCGE] 2.0.0 已启用 / 灰度=" + dispatch.chain().stage()
                        + " / 通道=" + cfg.attest().channel()
                        + " / 协议=" + cfg.attest().protocolVersion()
                        + " / 检测引擎=L0+L1+L2+L3");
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
        getLogger().info("[MCGE] 已停用");
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        dispatch.onLogout(e.getPlayer().getUniqueId(), null);
    }

    /** D051：鞘翅滑翔开关（含落地结束），即时同步，避免每秒同步的空窗误判。 */
    @EventHandler(ignoreCancelled = true)
    public void onToggleGlide(org.bukkit.event.entity.EntityToggleGlideEvent e) {
        if (e.getEntity() instanceof Player) {
            dispatch.onGlideToggle(e.getEntity().getUniqueId(), e.isGliding());
        }
    }

    /** D052：移动时即时同步头顶方块，避免每秒同步的空窗期误判顶头跑跳。 */
    @EventHandler(priority = org.bukkit.event.EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(org.bukkit.event.player.PlayerMoveEvent e) {
        dispatch.onHeadBlocked(e.getPlayer().getUniqueId(),
                McgeDispatch.headBlocked(e.getPlayer()));
    }

    /** D052：自己发射风弹（含风弹实体）产生合法击退冲量。 */
    @EventHandler(ignoreCancelled = true)
    public void onLaunch(org.bukkit.event.entity.ProjectileLaunchEvent e) {
        if (!e.getEntity().getType().name().contains("WIND_CHARGE")) return;
        if (e.getEntity().getShooter() instanceof Player) {
            dispatch.onImpulse(((Player) e.getEntity().getShooter()).getUniqueId());
        }
    }

    /** D052：手持风弹右键（部分核心不触发 ProjectileLaunchEvent 的兜底）。 */
    @EventHandler(ignoreCancelled = true)
    public void onInteract(org.bukkit.event.player.PlayerInteractEvent e) {
        org.bukkit.inventory.ItemStack it = e.getItem();
        if (it != null && it.getType().name().contains("WIND_CHARGE")
                && (e.getAction() == org.bukkit.event.block.Action.RIGHT_CLICK_AIR
                    || e.getAction() == org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK)) {
            dispatch.onImpulse(e.getPlayer().getUniqueId());
        }
    }

    @EventHandler
    public void onItemHeld(org.bukkit.event.player.PlayerItemHeldEvent e) {
        Bukkit.getScheduler().runTask(this, dispatch::syncPrivileges);
    }

    @EventHandler
    public void onJoin(org.bukkit.event.player.PlayerJoinEvent e) {
        Bukkit.getScheduler().runTask(this, dispatch::syncPrivileges);
    }

    /** 主线程世界层：真实距离算 Reach，不受客户端上报坐标影响。 */
    @EventHandler(ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent e) {
        if (!(e.getDamager() instanceof Player)) return;
        Player p = (Player) e.getDamager();
        if (p.hasPermission("mcge.bypass")) return;
        double dist = eyeDistance(p, e.getEntity());
        int id = e.getEntity().getEntityId();
        // 服务端独立视线判定：不受客户端上报朝向/坐标影响
        boolean blocked = !p.hasLineOfSight(e.getEntity());
        // D050：矛 Jab/Charge 命中即时刷新突进豁免窗口（syncPrivileges 每秒一次太慢）
        if (p.getInventory().getItemInMainHand().getType().name().contains("SPEAR")) {
            dispatch.onSpearAction(p.getUniqueId());
        }
        dispatch.onBukkitEvent(p.getUniqueId(),
                Observation.attack(System.currentTimeMillis(), dist, p.getLocation().getYaw(), id, blocked));
    }

    private double eyeDistance(Player p, org.bukkit.entity.Entity target) {
        org.bukkit.Location a = p.getEyeLocation();
        org.bukkit.Location b = target.getLocation();
        double h = b.getY() + (target.getHeight() * 0.85);
        return Math.sqrt((a.getX() - b.getX()) * (a.getX() - b.getX())
                + (a.getY() - h) * (a.getY() - h)
                + (a.getZ() - b.getZ()) * (a.getZ() - b.getZ()));
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        dispatch.onBukkitEvent(e.getPlayer().getUniqueId(),
                Observation.simple(Observation.Kind.DIG_FINISH, System.currentTimeMillis(), 0, null,
                        blockOccluded(e.getPlayer(), e.getBlock())));
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        dispatch.onBukkitEvent(e.getPlayer().getUniqueId(),
                Observation.simple(Observation.Kind.PLACE, System.currentTimeMillis(), 0, null,
                        blockOccluded(e.getPlayer(), e.getBlock())));
    }

    /**
     * 服务端射线追踪：从眼位朝目标方块中心发射，若先命中别的方块即为"穿墙交互"。
     * 只看 solid 命中，忽略空气/流体；返回 false 表示视线通畅。
     */
    private boolean blockOccluded(Player p, org.bukkit.block.Block b) {
        org.bukkit.Location eye = p.getEyeLocation();
        org.bukkit.Location center = b.getLocation().add(0.5, 0.5, 0.5);
        double dist = eye.distance(center);
        // D052：贴身/近身交互（贴墙挖、跳搭脚下放置）射线极易命中相邻方块的碰撞箱，
        // 属于自遮挡而非隔墙，3 格内一律不判。
        if (dist <= 3.0) return false;
        org.bukkit.util.Vector dir = center.toVector().subtract(eye.toVector()).normalize();
        org.bukkit.util.RayTraceResult hit = p.getWorld().rayTraceBlocks(eye, dir, dist);
        if (hit == null || hit.getHitBlock() == null || hit.getHitPosition() == null) return false;
        org.bukkit.block.Block h = hit.getHitBlock();
        if (h.getX() == b.getX() && h.getY() == b.getY() && h.getZ() == b.getZ()) return false;
        // 斜角边缘/相邻方块命中：射线擦到了目标旁边的方块，不是真隔墙
        if (Math.max(Math.abs(h.getX() - b.getX()),
                Math.max(Math.abs(h.getY() - b.getY()), Math.abs(h.getZ() - b.getZ()))) <= 1) return false;
        // 命中点必须明显早于目标方块，才说明中间确实隔了一层墙
        return hit.getHitPosition().distance(eye.toVector()) < dist - 1.0;
    }

    /** 传送重置检测状态，避免合法瞬移被判 Blink / Speed。 */
    @EventHandler(ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        dispatch.onBukkitEvent(e.getPlayer().getUniqueId(),
                Observation.simple(Observation.Kind.TELEPORT, System.currentTimeMillis(), 0, null));
    }

    public McgeDispatch dispatch() { return dispatch; }
    public McgeConfig config() { return cfg; }
    public McgePacketListener listener() { return listener; }
}
