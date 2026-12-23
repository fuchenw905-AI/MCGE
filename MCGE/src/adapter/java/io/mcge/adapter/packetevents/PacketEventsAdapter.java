package io.mcge.adapter.packetevents;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.EventManager;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.util.TimeStampMode;

/**
 * PE 生命周期与注册封装。
 * 只使用官方 getting-started / javadoc 已核验的 API；插件主类（JavaPlugin）
 * 的 load/init/terminate 装配留给 B4，本批不碰 Bukkit 依赖坐标。
 */
public final class PacketEventsAdapter {

    private final McgePacketListener listener;

    public PacketEventsAdapter(McgePacketListener listener) {
        this.listener = listener;
    }

    /** 在插件 onLoad() 且 PE 已完成 load() 之后调用。 */
    public void register() {
        EventManager events = PacketEvents.getAPI().getEventManager();
        // registerListener(PacketListener, PacketListenerPriority) 已核验
        events.registerListener(listener, PacketListenerPriority.NORMAL);
    }

    /** 在 PE init() 之前调用；timeStampMode 已核验。 */
    public void configureSettings() {
        PacketEvents.getAPI().getSettings()
                .checkForUpdates(true)
                .debug(false)
                .timeStampMode(TimeStampMode.MILLIS);
    }

    public McgePacketListener listener() { return listener; }

    // TODO(实机核验，B4)：PacketEvents.setAPI(SpigotPacketEventsBuilder.build(this))、
    // getAPI().load() / init() / terminate() 的调用点需放进 JavaPlugin 生命周期，
    // 并实机确认 kickOnPacketException 与本插件 CANCEL 语义不冲突。
}
