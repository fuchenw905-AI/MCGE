package io.mcge.check;

import io.mcge.core.Verdict;

/** 一次检测结论。checkId 必须是 BanReasonRenderer 的受控展示名，否则不计入 ban reason。 */
public final class Finding {
    public final String checkId;
    public final Verdict verdict;
    public final String detail;

    public Finding(String checkId, Verdict verdict, String detail) {
        this.checkId = checkId;
        this.verdict = verdict;
        this.detail = detail == null ? "" : detail;
    }

    @Override public String toString() { return checkId + "/" + verdict + " " + detail; }
}
