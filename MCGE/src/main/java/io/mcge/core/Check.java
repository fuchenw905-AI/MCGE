package io.mcge.core;

/** 判据统一接口；id() 必须是受控展示名，禁止自由文本（D007）。 */
public interface Check {
    String id();
    Verdict evaluate(PlayerSession s, Frame f);
}
