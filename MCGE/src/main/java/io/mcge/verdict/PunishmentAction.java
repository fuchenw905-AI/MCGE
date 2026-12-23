package io.mcge.verdict;

/** 判决层输出；灰度阶段会把 SETBACK/KICK/BAN 逐级降级为 WARN（铁律 6）。 */
public enum PunishmentAction { NONE, WARN, SETBACK, KICK, BAN }
