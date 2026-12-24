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

    /** 纯构造，绝不写 map：曾在 computeIfAbsent 的 mapping function 里 put 同一个 CHM，
     *  触发 `IllegalStateException: Recursive update`（D041 根因）。 */
    public PlayerSession create(UUID uuid) {
        return new PlayerSession(cfg, uuid, UUID.randomUUID().toString());
    }

    /** 网络线程调用：get + putIfAbsent 原子登记，mapping function 不碰任何 map。 */
    public PlayerSession bindUser(Object user, UUID uuid) {
        PlayerSession s = byUuid.get(uuid);
        if (s == null) {
            PlayerSession fresh = create(uuid);
            PlayerSession prev = byUuid.putIfAbsent(uuid, fresh);
            s = prev != null ? prev : fresh;
        }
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
