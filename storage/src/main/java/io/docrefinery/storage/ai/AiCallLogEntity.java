package io.docrefinery.storage.ai;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * 一次對外 AI 呼叫的稽核紀錄（表 ai_call_log）。只新增不修改。
 * storage 不相依 llm 模組，欄位以基本型別表示；由 api 從 AiCallRecord 轉入。
 */
@Entity
@Table(name = "ai_call_log")
public class AiCallLogEntity {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    /** 供應商：meta、typesafe、voyage。 */
    @Column(nullable = false)
    private String provider;

    @Column(nullable = false)
    private String model;

    @Column(nullable = false)
    private String purpose;

    @Column(name = "correlation_id")
    private String correlationId;

    @Column(name = "input_sha256", nullable = false)
    private String inputSha256;

    @Column(name = "input_chars", nullable = false)
    private int inputChars;

    @Column(name = "output_chars", nullable = false)
    private int outputChars;

    /** 遮罩後輸入；只在允許存原文時有值。 */
    @Column(name = "input_text")
    private String inputText;

    @Column(name = "output_text")
    private String outputText;

    @Column(name = "prompt_tokens")
    private Integer promptTokens;

    @Column(name = "completion_tokens")
    private Integer completionTokens;

    /** 供應商端 prompt caching 命中的輸入 token。 */
    @Column(name = "cached_tokens")
    private Integer cachedTokens;

    public Integer getCachedTokens() {
        return cachedTokens;
    }

    public void setCachedTokens(Integer cachedTokens) {
        this.cachedTokens = cachedTokens;
    }

    @Column(name = "finish_reason")
    private String finishReason;

    /** SUCCESS 或 FAILED。 */
    @Column(nullable = false)
    private String status;

    private String error;

    @Column(name = "latency_ms", nullable = false)
    private long latencyMs;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** JPA 用。 */
    protected AiCallLogEntity() {
    }

    /** 建立一筆紀錄，id 自動產生。欄位意義見 V3__ai_call_log.sql。 */
    public AiCallLogEntity(String tenantId, String provider, String model, String purpose, String correlationId,
            String inputSha256, int inputChars, int outputChars, String inputText, String outputText,
            Integer promptTokens, Integer completionTokens, String finishReason, String status, String error,
            long latencyMs, Instant createdAt) {
        this.id = UUID.randomUUID();
        this.tenantId = tenantId;
        this.provider = provider;
        this.model = model;
        this.purpose = purpose;
        this.correlationId = correlationId;
        this.inputSha256 = inputSha256;
        this.inputChars = inputChars;
        this.outputChars = outputChars;
        this.inputText = inputText;
        this.outputText = outputText;
        this.promptTokens = promptTokens;
        this.completionTokens = completionTokens;
        this.finishReason = finishReason;
        this.status = status;
        this.error = error;
        this.latencyMs = latencyMs;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public String getTenantId() {
        return tenantId;
    }

    public String getProvider() {
        return provider;
    }

    public String getModel() {
        return model;
    }

    public String getPurpose() {
        return purpose;
    }

    public String getCorrelationId() {
        return correlationId;
    }

    public Integer getPromptTokens() {
        return promptTokens;
    }

    public Integer getCompletionTokens() {
        return completionTokens;
    }

    public String getStatus() {
        return status;
    }

    public String getError() {
        return error;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
