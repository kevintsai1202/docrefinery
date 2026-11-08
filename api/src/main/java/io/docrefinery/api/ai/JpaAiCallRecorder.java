package io.docrefinery.api.ai;

import io.docrefinery.llm.audit.AiCallRecord;
import io.docrefinery.llm.audit.AiCallRecorder;
import io.docrefinery.storage.ai.AiCallLogEntity;
import io.docrefinery.storage.ai.AiCallLogRepository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 把 llm 模組的稽核紀錄寫進 storage 的 ai_call_log。
 * 用獨立交易（REQUIRES_NEW）：外層業務交易回滾時，已出境的呼叫紀錄仍要留下。
 */
public class JpaAiCallRecorder implements AiCallRecorder {

    /** 錯誤訊息保存上限，避免例外堆疊讓單筆紀錄過大。 */
    private static final int MAX_ERROR_CHARS = 2000;

    private final AiCallLogRepository repository;

    public JpaAiCallRecorder(AiCallLogRepository repository) {
        this.repository = repository;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(AiCallRecord r) {
        String error = r.error() == null || r.error().length() <= MAX_ERROR_CHARS ? r.error()
                : r.error().substring(0, MAX_ERROR_CHARS);
        AiCallLogEntity e = new AiCallLogEntity(r.tenant(), r.provider(), r.model(), r.purpose(), r.correlationId(),
                r.inputSha256(), r.inputChars(), r.outputChars(), r.inputText(), r.outputText(), r.promptTokens(),
                r.completionTokens(), r.finishReason(), r.status().name(), error, r.latencyMs(), r.createdAt());
        e.setCachedTokens(r.cachedTokens());
        repository.save(e);
    }
}
