package io.mcge.reputation;

import java.util.concurrent.atomic.AtomicBoolean;

/** 一次性 pending：CONSUMED 不可回退（D014 重放防护）。 */
public final class Pending {
    public final AttestationChallenge challenge;
    private final AtomicBoolean consumed = new AtomicBoolean(false);

    public Pending(AttestationChallenge challenge) { this.challenge = challenge; }

    public boolean consume() { return consumed.compareAndSet(false, true); }
    public boolean isConsumed() { return consumed.get(); }
}
