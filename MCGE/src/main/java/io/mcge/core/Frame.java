package io.mcge.core;

/**
 * 一帧观测。四种 MovePlayer 子类（Pos/PosRot/Rot/StatusOnly）只是增量写入本对象。
 * recvNs 是到达时刻，仅作观测，绝不作为 dt（D003）。
 */
public final class Frame {
    public final long seq;
    public final boolean hasPos;
    public final boolean hasRot;
    public final double dx, dy, dz;
    public final float yaw, pitch;
    public final boolean onGround;
    public final long recvNs;

    public Frame(long seq, boolean hasPos, boolean hasRot,
                 double dx, double dy, double dz,
                 float yaw, float pitch, boolean onGround, long recvNs) {
        this.seq = seq;
        this.hasPos = hasPos;
        this.hasRot = hasRot;
        this.dx = dx;
        this.dy = dy;
        this.dz = dz;
        this.yaw = yaw;
        this.pitch = pitch;
        this.onGround = onGround;
        this.recvNs = recvNs;
    }
}
