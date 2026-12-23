package io.mcge.reputation;

/** D015：任一触发即撤销 VERIFIED 降采样。 */
public enum EscalationCause { REPORT, SOFT, HARD, BREAKER, GRAY_HARD }
