package io.mcge.check;

import io.mcge.core.PlayerSession;

/** 适配层 → 调度层的检测入口。实现方负责把非 CANCEL 结论排到主线程判罚。 */
public interface CheckSink {
    /** 网络线程调用；返回 true 表示当前包应立即丢弃。 */
    boolean onObservation(PlayerSession s, Observation o);
    /** 主线程事件（Bukkit）调用；直接判罚，无包可丢。 */
    void onObservationMain(PlayerSession s, Observation o);
}
