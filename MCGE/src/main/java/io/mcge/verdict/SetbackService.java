package io.mcge.verdict;

import io.mcge.core.PlayerSession;

/**
 * 回拉边界：发带 teleport id 的位置包；收到匹配 Confirm Teleportation 前
 * 服务端忽略后续所有移动包（1.21.11 原生支持）。
 * 实现必须在**主线程**执行（铁律 3）。
 */
public interface SetbackService {
    void rollback(PlayerSession s);
}
