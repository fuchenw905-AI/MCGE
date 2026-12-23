package io.mcge.firewall;

/**
 * L0 前置校验所需的最小元数据。由适配层从原始包提取，抽象层只做纯计算。
 * B3 实装在 MCGE_API_DRAFT.md 的 FrameMeta 基础上补：seq / cursor / hasCursor /
 * hasEntityId / nbtBytes / nowMs / stateOrdinal（用于非法包序与累计速率）。
 * 不持有 ByteBuf、User、Player 等外部对象 → 可脱离 Bukkit/PE 单测。
 */
public final class FrameMeta {
    public final int rawBytes;
    public final int nbtDepth;
    public final int maxStringLen;
    public final int entityId;
    public final double x, y, z;
    public final float yaw, pitch;
    public final int face;
    public final boolean hasNbt;

    public final long seq;
    public final long nowMs;
    public final boolean hasCursor;
    public final float cursorX, cursorY, cursorZ;
    public final boolean hasEntityId;
    public final int nbtBytes;
    public final int stateOrdinal;   // 0=handshake 1=status 2=login 3=configuration 4=play

    public FrameMeta(int rawBytes, int nbtDepth, int maxStringLen, int entityId,
                     double x, double y, double z, float yaw, float pitch, int face,
                     boolean hasNbt, long seq, long nowMs, boolean hasCursor,
                     float cursorX, float cursorY, float cursorZ,
                     boolean hasEntityId, int nbtBytes, int stateOrdinal) {
        this.rawBytes = rawBytes;
        this.nbtDepth = nbtDepth;
        this.maxStringLen = maxStringLen;
        this.entityId = entityId;
        this.x = x; this.y = y; this.z = z;
        this.yaw = yaw; this.pitch = pitch;
        this.face = face;
        this.hasNbt = hasNbt;
        this.seq = seq;
        this.nowMs = nowMs;
        this.hasCursor = hasCursor;
        this.cursorX = cursorX; this.cursorY = cursorY; this.cursorZ = cursorZ;
        this.hasEntityId = hasEntityId;
        this.nbtBytes = nbtBytes;
        this.stateOrdinal = stateOrdinal;
    }

    /** 单测/适配层构造正常包的便捷工厂。 */
    public static FrameMeta normal(long nowMs) {
        return new FrameMeta(64, 0, 0, 0, 0, 64, 0, 0, 0, 0,
                false, 0, nowMs, false, 0, 0, 0, false, 0, 4);
    }

    // ---- 不可变变体构造（单测与适配层共用） ----
    private FrameMeta with(int raw, int depth, int str, int eid,
                           double px, double py, double pz, float yw, float pt, int fc,
                           boolean nbt, boolean cur, float cx, float cy, float cz,
                           boolean hasEid, int nb, int state) {
        return new FrameMeta(raw, depth, str, eid, px, py, pz, yw, pt, fc,
                nbt, seq, nowMs, cur, cx, cy, cz, hasEid, nb, state);
    }

    public FrameMeta withX(double v) { return with(rawBytes, nbtDepth, maxStringLen, entityId, v, y, z, yaw, pitch, face, hasNbt, hasCursor, cursorX, cursorY, cursorZ, hasEntityId, nbtBytes, stateOrdinal); }
    public FrameMeta withY(double v) { return with(rawBytes, nbtDepth, maxStringLen, entityId, x, v, z, yaw, pitch, face, hasNbt, hasCursor, cursorX, cursorY, cursorZ, hasEntityId, nbtBytes, stateOrdinal); }
    public FrameMeta withYaw(float v) { return with(rawBytes, nbtDepth, maxStringLen, entityId, x, y, z, v, pitch, face, hasNbt, hasCursor, cursorX, cursorY, cursorZ, hasEntityId, nbtBytes, stateOrdinal); }
    public FrameMeta withFace(int v) { return with(rawBytes, nbtDepth, maxStringLen, entityId, x, y, z, yaw, pitch, v, hasNbt, hasCursor, cursorX, cursorY, cursorZ, hasEntityId, nbtBytes, stateOrdinal); }
    public FrameMeta withState(int v) { return with(rawBytes, nbtDepth, maxStringLen, entityId, x, y, z, yaw, pitch, face, hasNbt, hasCursor, cursorX, cursorY, cursorZ, hasEntityId, nbtBytes, v); }
    public FrameMeta withEntityId(int v) { return with(rawBytes, nbtDepth, maxStringLen, v, x, y, z, yaw, pitch, face, hasNbt, hasCursor, cursorX, cursorY, cursorZ, true, nbtBytes, stateOrdinal); }
    public FrameMeta withCursor(float a, float b, float c) { return with(rawBytes, nbtDepth, maxStringLen, entityId, x, y, z, yaw, pitch, face, hasNbt, true, a, b, c, hasEntityId, nbtBytes, stateOrdinal); }
    public FrameMeta withRawBytes(int v) { return with(v, nbtDepth, maxStringLen, entityId, x, y, z, yaw, pitch, face, hasNbt, hasCursor, cursorX, cursorY, cursorZ, hasEntityId, nbtBytes, stateOrdinal); }
    public FrameMeta withNbtDepth(int v) { return with(rawBytes, v, maxStringLen, entityId, x, y, z, yaw, pitch, face, hasNbt, hasCursor, cursorX, cursorY, cursorZ, hasEntityId, nbtBytes, stateOrdinal); }
    public FrameMeta withMaxStringLen(int v) { return with(rawBytes, nbtDepth, v, entityId, x, y, z, yaw, pitch, face, hasNbt, hasCursor, cursorX, cursorY, cursorZ, hasEntityId, nbtBytes, stateOrdinal); }
    /** 标记含 NBT：rawBytes 与 nbtBytes 同步设为该值，模拟大 NBT 包。 */
    public FrameMeta withNbt(int v) { return with(v, nbtDepth, maxStringLen, entityId, x, y, z, yaw, pitch, face, true, hasCursor, cursorX, cursorY, cursorZ, hasEntityId, v, stateOrdinal); }
}
