package io.mcge.bukkit;

import io.mcge.config.McgeConfig;
import io.mcge.core.PlayerSession;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Bukkit Player(UUID) ↔ 抽象层 PlayerSession；PE 的 User 对象由监听器自行映射。 */
public final class SessionRegistry {
    private final McgeConfig cfg;
    private final Map<UUID, PlayerSession> byUuid = new ConcurrentHashMap<>();
    private final Map<Object, PlayerSession> byUser = new ConcurrentHashMap<>();

    public SessionRegistry(McgeConfig cfg) { this.cfg = cfg; }

    public PlayerSession create(UUID uuid) {
        PlayerSession s = new PlayerSession(cfg, uuid, UUID.randomUUID().toString());
        byUuid.put(uuid, s);
        return s;
    }

    public PlayerSession bindUser(Object user, UUID uuid) {
        PlayerSession s = byUuid.computeIfAbsent(uuid, this::create);
        byUser.put(user, s);
        return s;
    }

    public PlayerSession byUser(Object user) { return byUser.get(user); }
    public PlayerSession byUuid(UUID uuid) { return byUuid.get(uuid); }

    public void remove(UUID uuid, Object user) {
        byUuid.remove(uuid);
        if (user != null) byUser.remove(user);
    }

    public Map<UUID, PlayerSession> all() { return byUuid; }
}
