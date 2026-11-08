package io.docrefinery.api.web;

import io.docrefinery.api.settings.RuntimeSettings;
import io.docrefinery.pipeline.retrieval.RetrievalModels.Result;
import io.docrefinery.pipeline.retrieval.RetrievalOptions;
import io.docrefinery.pipeline.retrieval.RetrievalPipeline;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * RAG 檢索（階段 2）：問題 → 關鍵字、混合檢索、篩選、擴展、token 預算，回傳送 LLM 的內容（附來源）與每一步的紀錄。
 * 選項預設取設定頁（專案可覆寫），請求可逐次覆寫（評測比較不同組合用）。
 */
@RestController
@RequestMapping("/api/v1/projects/{id}/retrieve")
public class RetrievalController {

    private final ObjectProvider<RetrievalPipeline> pipeline;
    private final RuntimeSettings settings;
    private final io.docrefinery.api.project.ProjectService projects;

    public RetrievalController(ObjectProvider<RetrievalPipeline> pipeline, RuntimeSettings settings,
            io.docrefinery.api.project.ProjectService projects) {
        this.pipeline = pipeline;
        this.settings = settings;
        this.projects = projects;
    }

    /**
     * 檢索請求；選項欄位為 null 時用設定值。
     *
     * @param question 問題
     */
    public record RetrieveRequest(String question, Boolean keywords, Boolean useDigests, Double vectorMinScore,
                                  Integer maxCandidates, RetrievalOptions.Filter filter, Double jevThreshold,
                                  Double rerankThreshold, Integer rerankKeep, RetrievalOptions.Expansion expansion,
                                  Integer tokenBudget, Integer perDocument, Integer multiDocThreshold) {
    }

    @PostMapping
    public Result retrieve(@PathVariable UUID id, @RequestBody RetrieveRequest body) {
        if (projects.find(id).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到專案：" + id);
        }
        if (body.question() == null || body.question().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "問題不可空白");
        }
        RetrievalPipeline p = pipeline.getIfAvailable();
        if (p == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "未設定向量模型，無法檢索");
        }
        RetrievalOptions d = settings.retrievalOptions(id);
        RetrievalOptions o = new RetrievalOptions(
                or(body.keywords(), d.keywords()), or(body.useDigests(), d.useDigests()),
                or(body.vectorMinScore(), d.vectorMinScore()), or(body.maxCandidates(), d.maxCandidates()),
                or(body.filter(), d.filter()), or(body.jevThreshold(), d.jevThreshold()),
                or(body.rerankThreshold(), d.rerankThreshold()), or(body.rerankKeep(), d.rerankKeep()),
                or(body.expansion(), d.expansion()), or(body.tokenBudget(), d.tokenBudget()),
                or(body.perDocument(), d.perDocument()), or(body.multiDocThreshold(), d.multiDocThreshold()));
        try {
            return p.retrieve(id, body.question().strip(), o);
        } catch (IllegalStateException e) {
            // 缺 Jev 或重排模型等設定問題：回 400 並說明
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    private static <T> T or(T value, T fallback) {
        return value == null ? fallback : value;
    }
}
