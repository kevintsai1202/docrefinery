package io.docrefinery.api.project;

import io.docrefinery.core.profile.DomainProfile;
import io.docrefinery.core.profile.TopicDefinition;
import io.docrefinery.llm.audit.CorrelationIds;
import io.docrefinery.llm.chat.LlmGateway;
import io.docrefinery.llm.chat.ModelRole;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 依領域請 LLM 建議專案議題（不存檔；使用者勾選、補充後才由 {@link ProjectService} 儲存）。
 * 經 LlmGateway 出境（遮罩、稽核、重試），稽核關聯 ID 為專案 id。
 */
public class TopicSuggester {

    /** 建議數上限（使用者還要逐一勾選，太多反而難用）。 */
    public static final int MAX_SUGGESTIONS = 20;

    private final LlmGateway gateway;

    public TopicSuggester(LlmGateway gateway) {
        this.gateway = gateway;
    }

    /** LLM 結構化輸出。 */
    public record Suggestions(List<TopicDefinition> topics) {
    }

    /**
     * 取得建議議題。
     *
     * @param domain      專案的領域
     * @param projectId   專案 id（稽核關聯）
     * @param projectName 專案名稱（提示模型專案用途）
     * @return 去除空白與重複名稱、最多 {@link #MAX_SUGGESTIONS} 個
     */
    public List<TopicDefinition> suggest(DomainProfile domain, UUID projectId, String projectName) {
        StringBuilder prompt = new StringBuilder()
                .append("你在協助建立文件知識庫的議題分類清單。之後每段文件內容會被歸類到其中一個議題，")
                .append("用來彙整同議題、跨文件（例如跨縣市、跨年度）的資料。\n\n")
                .append("領域：").append(domain.name()).append('\n');
        if (domain.description() != null) {
            prompt.append("領域說明：").append(domain.description()).append('\n');
        }
        prompt.append("專案名稱：").append(projectName).append("\n\n");
        if (!domain.seedTopics().isEmpty()) {
            prompt.append("此領域常見議題（可採用、調整或補充）：\n");
            for (TopicDefinition t : domain.seedTopics()) {
                prompt.append("- ").append(t.name());
                if (t.description() != null) {
                    prompt.append("：").append(t.description());
                }
                prompt.append('\n');
            }
            prompt.append('\n');
        }
        prompt.append("請依專案名稱推測用途，提出 8 到 15 個議題。要求：彼此不重疊、名稱精簡（10 字內）、")
                .append("用繁體中文（台灣用語）；description 寫出歸入此議題的判斷依據（包含哪些內容），一句話。");
        Suggestions s = gateway.structured(ModelRole.SYNTHESIS, "suggest-topics", prompt.toString(),
                Suggestions.class, CorrelationIds.project(projectId));
        return clean(s == null ? List.of() : s.topics());
    }

    /** 去除空白名稱、保留名稱「其他」、重複名稱，限制數量。 */
    private static List<TopicDefinition> clean(List<TopicDefinition> topics) {
        Set<String> seen = new LinkedHashSet<>();
        List<TopicDefinition> out = new ArrayList<>();
        for (TopicDefinition t : topics == null ? List.<TopicDefinition>of() : topics) {
            String name = t == null || t.name() == null ? "" : t.name().strip();
            // 「其他」保留給歸類時的無對應選項，儲存會被拒絕，建議時就先濾掉
            if (name.isEmpty() || ProjectService.OTHER_TOPIC.equals(name) || !seen.add(name)) {
                continue;
            }
            String desc = t.description() == null || t.description().isBlank() ? null : t.description().strip();
            out.add(new TopicDefinition(name, desc));
            if (out.size() == MAX_SUGGESTIONS) {
                break;
            }
        }
        return out;
    }
}
