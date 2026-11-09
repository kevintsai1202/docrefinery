package io.docrefinery.api.task;

import io.docrefinery.adapters.pdf.PdfRegions;
import io.docrefinery.api.settings.RuntimeSettings;
import io.docrefinery.core.doc.BBox;
import io.docrefinery.core.doc.TextBlock;
import io.docrefinery.core.doc.UnifiedDoc;
import io.docrefinery.llm.audit.AiCallRecord;
import io.docrefinery.llm.chat.LlmGateway;
import io.docrefinery.llm.chat.ModelRole;
import io.docrefinery.pipeline.formula.FormulaTranscriber;
import io.docrefinery.storage.ai.AiResultCacheStore;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 公式看圖轉 LaTeX 的 api 端：PDFBox 依公式版面框截圖 → 經 LlmGateway 看圖（依圖片雜湊快取）→ FormulaTranscriber 驗證。
 *
 * <p>設定 {@code formula.llm-extraction} 讀全域值：解析結果依檔案雜湊跨專案共用（parse_task 不屬於專案），
 * 所以不能依專案開關。稽核只記圖片 SHA-256（架構原則 2）。
 */
public class FormulaLlmSupport implements ParseWorker.FormulaStep {

    private static final Logger log = LoggerFactory.getLogger(FormulaLlmSupport.class);
    /** 截圖長邊上限（與表格看圖相同）。 */
    private static final int MAX_IMAGE_SIDE = 1568;
    /** 截圖外擴（公式的上下標常貼著版面框邊緣）。 */
    private static final double PAD = 0.01;
    private static final String PURPOSE = "formula-latex";

    private final LlmGateway gateway;
    private final AiResultCacheStore cache;
    private final RuntimeSettings settings;
    private final Clock clock;
    /** LLM 模型名稱（快取鍵的一部分）。 */
    private final String model;
    private final FormulaTranscriber transcriber = new FormulaTranscriber();

    public FormulaLlmSupport(LlmGateway gateway, AiResultCacheStore cache, RuntimeSettings settings, Clock clock,
                             String model) {
        this.gateway = gateway;
        this.cache = cache;
        this.settings = settings;
        this.clock = clock;
        this.model = model;
    }

    /** 設定關閉、沒有要轉的公式、或讀不到 PDF 時回傳原文件。 */
    @Override
    public UnifiedDoc apply(UnifiedDoc doc, byte[] pdf, UUID taskId) {
        if (!settings.getBool("formula.llm-extraction", null)) {
            return doc;
        }
        List<TextBlock> todo = doc.textBlocks().stream().filter(FormulaTranscriber::needsTranscription).toList();
        if (todo.isEmpty()) {
            return doc;
        }
        try (PdfRegions regions = PdfRegions.open(pdf)) {
            UnifiedDoc out = transcriber.transcribe(doc, source(regions), this::image, "parse-task:" + taskId);
            long failed = out.issues().stream().filter(i -> "formula".equals(i.component())).count()
                    - doc.issues().stream().filter(i -> "formula".equals(i.component())).count();
            log.info("任務 {} 公式轉錄 {} 個，未通過 {} 個", taskId, todo.size(), failed);
            return out;
        } catch (IOException e) {
            log.warn("任務 {} 公式轉錄略過：讀不到 PDF（{}）", taskId, e.toString());
            return doc;
        }
    }

    private static FormulaTranscriber.Source source(PdfRegions regions) {
        return new FormulaTranscriber.Source() {
            @Override
            public List<String> lines(int pageNo, BBox box) {
                try {
                    return regions.lines(pageNo, box);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }

            @Override
            public byte[] crop(int pageNo, BBox box) {
                try {
                    return regions.cropPng(pageNo, box, MAX_IMAGE_SIDE, PAD);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        };
    }

    /** 看圖呼叫：依（提示詞版本、圖片雜湊）快取，同一張公式重新解析不重複付費。 */
    private String image(String prompt, byte[] png, String correlationId) {
        String key = AiResultCacheStore.key("formula", model, PURPOSE, FormulaTranscriber.PROMPT_VERSION,
                prompt + "\n" + AiCallRecord.sha256Bytes(png));
        Optional<String> hit = cache.get(key, clock.instant());
        if (hit.isPresent()) {
            return hit.get();
        }
        String result = gateway.textWithImage(ModelRole.EXTRACTION, PURPOSE, prompt, png, "image/png", correlationId);
        cache.put(key, "formula", model, PURPOSE, result, clock.instant());
        return result;
    }
}
