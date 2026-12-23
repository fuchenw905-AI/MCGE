package io.mcge.check;

/** 一次观测。适配层（网络线程）与 Bukkit 事件层（主线程）统一产出本对象。 */
public final class Observation {

    public enum Kind {
        POSITION, ROTATION, FLYING_FLAGS, ATTACK, SWING, CLICK,
        DIG_START, DIG_CANCEL, DIG_FINISH, PLACE, ABILITIES,
        ENTITY_ACTION, KEEP_ALIVE, PONG, WINDOW_CLICK, TELEPORT
    }

    public final Kind kind;
    public final long nowMs;
    public final boolean hasPos, hasRot, onGround;
    public final double x, y, z, dx, dy, dz;
    public final float yaw, pitch;
    /** 主线程算出的攻击距离；网络层恒为 -1。 */
    public final double targetDist;
    public final int intValue;
    public final String text;

    private Observation(Kind kind, long nowMs, boolean hasPos, boolean hasRot, boolean onGround,
                        double x, double y, double z, double dx, double dy, double dz,
                        float yaw, float pitch, double targetDist, int intValue, String text) {
        this.kind = kind; this.nowMs = nowMs;
        this.hasPos = hasPos; this.hasRot = hasRot; this.onGround = onGround;
        this.x = x; this.y = y; this.z = z;
        this.dx = dx; this.dy = dy; this.dz = dz;
        this.yaw = yaw; this.pitch = pitch;
        this.targetDist = targetDist; this.intValue = intValue; this.text = text;
    }

    public static Observation movement(long now, boolean hasPos, boolean hasRot, boolean onGround,
                                       double x, double y, double z, double dx, double dy, double dz,
                                       float yaw, float pitch) {
        return new Observation(hasPos ? Kind.POSITION : Kind.ROTATION, now, hasPos, hasRot, onGround,
                x, y, z, dx, dy, dz, yaw, pitch, -1, 0, null);
    }

    public static Observation simple(Kind k, long now, int intValue, String text) {
        return new Observation(k, now, false, false, false,
                0, 0, 0, 0, 0, 0, 0, 0, -1, intValue, text);
    }

    /** 主线程攻击观测：真实服务端距离 + 攻击者朝向。 */
    public static Observation attack(long now, double dist, float yaw, int targetId) {
        return new Observation(Kind.ATTACK, now, false, false, false,
                0, 0, 0, 0, 0, 0, yaw, 0, dist, targetId, null);
    }
}
