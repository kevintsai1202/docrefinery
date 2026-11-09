package io.docrefinery.api.audit;

import io.docrefinery.adapters.pdf.PdfRegions;
import io.docrefinery.core.doc.BBox;
import io.docrefinery.core.storage.ObjectStore;
import io.docrefinery.llm.audit.AiCallRecord;
import io.docrefinery.llm.chat.LlmGateway;
import io.docrefinery.llm.chat.ModelRole;
import io.docrefinery.pipeline.table.audit.AuditVerifier;
import io.docrefinery.storage.ai.AiResultCacheStore;
import io.docrefinery.storage.audit.AuditStore;
import java.io.IOException;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 稽核的 LLM 看原表確認（api 端）：依表格位置從原始 PDF 截圖 → 經 LlmGateway 看圖（依圖片與提示詞雜湊快取）→
 * AuditVerifier 驗證。圖片送雲端模型、稽核紀錄只存雜湊（架構原則 2）。
 */
public class AuditLlmCheck implements AuditService.LlmCheck {

    /** 截圖長邊上限（與表格看圖相同）。 */
    private static final int MAX_IMAGE_SIDE = 1568;
    /** 截圖外擴（表頭、表名常在框外一點點）。 */
    private static final double PAD = 0.02;
    private static final String PURPOSE = "audit-verify";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ObjectStore objects;
    private final LlmGateway gateway;
    private final AiResultCacheStore cache;
    private final Clock clock;
    /** LLM 模型名稱（快取鍵的一部分）。 */
    private final String model;

    public AuditLlmCheck(ObjectStore objects, LlmGateway gateway, AiResultCacheStore cache, Clock clock, String model) {
        this.objects = objects;
        this.gateway = gateway;
        this.cache = cache;
        this.clock = clock;
        this.model = model;
    }

    @Override
    public AuditVerifier.Result check(AuditStore.VerifyTarget t, AuditVerifier.Detail detail) {
        Optional<byte[]> pdf = objects.get(t.objectKey());
        if (pdf.isEmpty()) {
            return new AuditVerifier.Result(AuditVerifier.Verdict.UNSURE, "物件儲存找不到原檔", List.of());
        }
        JsonNode b = JSON.readTree(t.bboxJson());
        BBox box = new BBox(b.path("x0").asDouble(), b.path("y0").asDouble(), b.path("x1").asDouble(), b.path("y1").asDouble());
        try (PdfRegions regions = PdfRegions.open(pdf.get())) {
            byte[] png = regions.cropPng(t.pageNo(), box, MAX_IMAGE_SIDE, PAD);
            List<String> lines = regions.lines(t.pageNo(), box);
            String prompt = AuditVerifier.prompt(t.finding().title(), detail);
            String out = cached(prompt, png, "audit-finding:" + t.finding().id());
            return AuditVerifier.evaluate(out, detail, lines);
        } catch (IOException e) {
            return new AuditVerifier.Result(AuditVerifier.Verdict.UNSURE, "讀不到 PDF：" + e.getMessage(), List.of());
        }
    }

    /** 看圖呼叫，依（提示詞版本、提示詞＋圖片雜湊）快取：重跑稽核不重複付費。 */
    private String cached(String prompt, byte[] png, String correlationId) {
        String key = AiResultCacheStore.key("audit", model, PURPOSE, AuditVerifier.PROMPT_VERSION,
                prompt + "\n" + AiCallRecord.sha256Bytes(png));
        Optional<String> hit = cache.get(key, clock.instant());
        if (hit.isPresent()) {
            return hit.get();
        }
        String result = gateway.textWithImage(ModelRole.EXTRACTION, PURPOSE, prompt, png, "image/png", correlationId);
        cache.put(key, "audit", model, PURPOSE, result, clock.instant());
        return result;
    }
}
