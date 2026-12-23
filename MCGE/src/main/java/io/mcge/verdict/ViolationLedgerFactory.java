package io.mcge.verdict;

/** 隐藏 SimpleViolationLedger 的包内实现细节，只暴露工厂。 */
public final class ViolationLedgerFactory {
    public ViolationLedger create() { return new SimpleViolationLedger(); }
}
