package io.docrefinery.pipeline.classify;

import io.docrefinery.core.profile.TopicDefinition;
import io.docrefinery.llm.audit.AiCallException;
import io.docrefinery.llm.audit.CorrelationIds;
import io.docrefinery.llm.jev.JevAnswer;
import io.docrefinery.llm.jev.JevClient;
import io.docrefinery.llm.jev.JevQuestion;
import io.docrefinery.storage.chunk.ChunkTopicRow;
import io.docrefinery.storage.chunk.StoredChunk;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * 切塊議題歸類（GraphRAG 規劃 9.1 ④）：每個切塊一題 Jev Choice，選項是專案議題加「其他」。
 * 歸「其他」或信心低於門檻的標為待審（低信心轉人工）。切塊平行送出，JevClient 的平行上限負責限流。
 * 任一切塊失敗（重試用盡）整份失敗，由呼叫端標記 FAILED。
 */
public class ChunkClassifier {

    /** 不屬於任何議題的選項名稱（使用者議題不得同名）。 */
    public static final String OTHER = "其他";

    private final JevClient jev;
    /** confidence 低於此值待審（Jev 的分布集中度，不是正確率；門檻需依實際資料調整）。 */
    private final double reviewThreshold;
    /** 送給 Jev 的內容字數上限：表格切塊不受切塊字數限制，過長會被 Jev 以不可重試的 400 拒絕。 */
    private final int maxContentChars;

    public ChunkClassifier(JevClient jev, double reviewThreshold, int maxContentChars) {
        this.jev = jev;
        this.reviewThreshold = reviewThreshold;
        this.maxContentChars = maxContentChars;
    }

    /**
     * 歸類一份文件的切塊。
     *
     * @param documentId 文件 id（稽核關聯）
     * @param chunks     切塊，依序號
     * @param topics     專案議題（不含「其他」）
     * @return 與 chunks 同順序的歸類結果
     * @throws AiCallException 任一切塊呼叫失敗
     */
    public List<ChunkTopicRow> classify(UUID documentId, List<StoredChunk> chunks, List<TopicDefinition> topics) {
        return classify(documentId, chunks, topics, reviewThreshold, maxContentChars);
    }

    /**
     * 歸類一份文件的切塊（門檻與內容上限由呼叫端依專案設定傳入）。
     */
    public List<ChunkTopicRow> classify(UUID documentId, List<StoredChunk> chunks, List<TopicDefinition> topics,
            double reviewThreshold, int maxContentChars) {
        if (chunks.isEmpty()) {
            return List.of();
        }
        JevQuestion question = question(topics);
        String correlationId = CorrelationIds.document(documentId);
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<ChunkTopicRow>> futures = new ArrayList<>();
            for (StoredChunk c : chunks) {
                futures.add(pool.submit(() -> classifyOne(c, question, correlationId, reviewThreshold, maxContentChars)));
            }
            List<ChunkTopicRow> rows = new ArrayList<>(chunks.size());
            for (Future<ChunkTopicRow> f : futures) {
                rows.add(f.get());
            }
            return rows;
        } catch (ExecutionException e) {
            throw e.getCause() instanceof AiCallException a ? a
                    : new AiCallException("議題歸類失敗：" + e.getCause().getMessage(), e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AiCallException("議題歸類被中斷", e);
        }
    }

    private ChunkTopicRow classifyOne(StoredChunk c, JevQuestion question, String correlationId,
            double reviewThreshold, int maxContentChars) {
        String content = c.content().length() <= maxContentChars ? c.content()
                : c.content().substring(0, maxContentChars);
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("heading_path", String.join(" > ", c.headingPath()));
        state.put("content", content);
        Map<String, JevAnswer> answers = jev.ask("classify-topic", state, Map.of("topic", question), correlationId);
        if (!(answers.get("topic") instanceof JevAnswer.Choice choice)) {
            throw new AiCallException("Jev 未回傳議題選擇（切塊 " + c.ordinal() + "）", true);
        }
        boolean review = OTHER.equals(choice.choice()) || choice.confidence() < reviewThreshold;
        return new ChunkTopicRow(c.id(), choice.choice(), choice.confidence(), choice.probabilities(), review);
    }

    /** Choice 選項：議題名稱 → 說明（沒有說明用名稱），最後加「其他」。問題 ID 不送給模型，說明寫完整。 */
    private static JevQuestion question(List<TopicDefinition> topics) {
        Map<String, String> criteria = new LinkedHashMap<>();
        for (TopicDefinition t : topics) {
            criteria.put(t.name(), t.description() == null || t.description().isBlank() ? t.name() : t.description());
        }
        criteria.put(OTHER, "不屬於以上任何議題");
        return new JevQuestion.Choice(
                "這段文件內容（`content`，所屬章節為 `heading_path`）主要在談哪一個議題？依內容實質判斷，不只看關鍵字。",
                criteria);
    }
}
