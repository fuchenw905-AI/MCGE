package io.mcge.adapter.packetevents;

import io.mcge.core.PlayerSession;
import io.mcge.reputation.AttestationChallenge;
import io.mcge.reputation.AttestationService;

/**
 * 适配层与抽象层之间的发送侧边界。
 *
 * 发 configuration 阶段挑战需要 WrapperConfigServerPluginMessage，其构造器与
 * prepareForSend / sendPacket 的具体调用链**未在官方 javadoc 核验**，
 * 因此 B3 只定义接口 + 一个不假装能发包的空实现，绝不编造 PE 调用。
 * B4 拿到 2.11.0 jar 后实机核验，再提供真实实现。
 */
public interface AttestationDispatch {

    /** 在 configuration 阶段（或 play 首帧补发）发出挑战。 */
    void sendChallenge(PlayerSession s, AttestationChallenge c);

    /** ESCALATED 时可选拉一路客户端遥测（只作加档信号，不作证据，D009）。 */
    void requestTelemetry(PlayerSession s);

    /** 熔断后的本地动作（告警/计数），不进判决链。 */
    void onBreaker(PlayerSession s, String checkId);

    /** 把信誉层接到调度器上的标准做法，供 B4 装配时复用。 */
    static AttestationDispatch nop() {
        return new AttestationDispatch() {
            public void sendChallenge(PlayerSession s, AttestationChallenge c) { }
            public void requestTelemetry(PlayerSession s) { }
            public void onBreaker(PlayerSession s, String checkId) { }
        };
    }
}
