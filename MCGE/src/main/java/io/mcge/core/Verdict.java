package io.mcge.core;

/** CANCEL/BREAKER 归 L0 防火墙，不进处罚链；SOFT 不进踢计数（D006/D010）。 */
public enum Verdict { PASS, SOFT, HARD, CANCEL, BREAKER }
