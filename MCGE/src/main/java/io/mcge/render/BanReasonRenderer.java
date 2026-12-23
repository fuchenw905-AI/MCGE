package io.mcge.render;

import io.mcge.config.McgeConfig;
import io.mcge.core.PlayerSession;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 三行 ban reason 渲染（D007）。
 * 第一行：受控展示名去重 + 按次数降序 + 最多 6 项 + 等N项。
 * 第二/三行：config 可热改，第二行插入短码 {code}。
 * 输出交给 Bukkit 适配层写进 BanList API 的 reason（\n 换行），**不 dispatch /ban**。
 */
public final class BanReasonRenderer {

    /** 受控展示名白名单；AC = 连点器（GLOSSARY）。禁止自由文本。 */
    private static final List<String> DISPLAY = List.of(
            "Fly", "Speed", "NoFall", "Reach", "KillAura", "AC",
            "Timer", "Blink", "Scaffold", "FastBreak", "NoSlow", "Jesus");

    private static final int MAX_SHOW = 6;
    private static final int MAX_TOTAL_CHARS = 140;

    private final McgeConfig cfg;
    private final Map<java.util.UUID, Map<String, Integer>> counts = new java.util.concurrent.ConcurrentHashMap<>();

    public BanReasonRenderer(McgeConfig cfg) { this.cfg = cfg; }

    /** 记录一次触发；checkId 必须是受控展示名，否则忽略（防日志注入）。 */
    public void note(PlayerSession s, String checkId) {
        if (!DISPLAY.contains(checkId)) return;
        counts.computeIfAbsent(s.uuid(), u -> new LinkedHashMap<>())
              .merge(checkId, 1, Integer::sum);
    }

    public void reset(PlayerSession s) { counts.remove(s.uuid()); }

    /** 三行 reason；超长时截断第一行，保证申诉行不被 UI 挤掉。 */
    public String render(PlayerSession s, String code) {
        String line1 = "[MCGE] 封禁原因：" + firstLine(s);
        String line2 = cfg.ban().reasonLine2().replace("{code}", "#" + code);
        String line3 = cfg.ban().reasonLine3();
        String out = line1 + "\n" + line2 + "\n" + line3;
        if (out.length() > MAX_TOTAL_CHARS) {
            int room = MAX_TOTAL_CHARS - (line2.length() + line3.length() + 2);
            if (room < 24) room = 24;
            String head = "[MCGE] 封禁原因：";
            String body = line1.substring(head.length());
            if (body.length() > room - head.length()) body = body.substring(0, Math.max(1, room - head.length()));
            out = head + body + "\n" + line2 + "\n" + line3;
        }
        return out;
    }

    private String firstLine(PlayerSession s) {
        Map<String, Integer> m = counts.get(s.uuid());
        if (m == null || m.isEmpty()) return "多项异常";
        List<Map.Entry<String, Integer>> es = new ArrayList<>(m.entrySet());
        es.sort((a, b) -> b.getValue().compareTo(a.getValue()));
        StringBuilder sb = new StringBuilder();
        int show = Math.min(MAX_SHOW, es.size());
        for (int i = 0; i < show; i++) {
            if (i > 0) sb.append(' ');
            sb.append(es.get(i).getKey());
        }
        if (es.size() > show) sb.append(" 等").append(es.size()).append("项");
        return sb.toString();
    }
}
