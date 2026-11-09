package io.docrefinery.api.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.docrefinery.core.doc.EngineInfo;
import io.docrefinery.core.doc.Page;
import io.docrefinery.core.doc.UnifiedDoc;
import io.docrefinery.core.doc.UnifiedDocJson;
import io.docrefinery.core.parse.ParseOptions;
import io.docrefinery.core.parse.ParseSource;
import io.docrefinery.core.parse.ParserAdapter;
import io.docrefinery.core.parse.ParserException;
import io.docrefinery.core.storage.ObjectStore;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * 背景 worker 的流程邏輯（交易層以 mock 取代，不需資料庫）。
 */
class ParseWorkerTest {

    private static final UUID ID = UUID.randomUUID();

    private TaskTransactions tx;
    private ObjectStore store;
    private RecordingParser parser;
    private ParseWorker worker;
    /** 模擬資料庫裡的批次內容。 */
    private final List<String> savedBatches = new ArrayList<>();

    @BeforeEach
    void setUp() {
        tx = mock(TaskTransactions.class);
        store = mock(ObjectStore.class);
        parser = new RecordingParser();
        worker = new ParseWorker(tx, store, parser, new ImageOffloader(store), true);
        when(tx.batchContents(ID)).thenAnswer(inv -> List.copyOf(savedBatches));
        org.mockito.Mockito.doAnswer(inv -> savedBatches.add(inv.getArgument(3)))
                .when(tx).saveBatch(eq(ID), anyInt(), any(PageRange.class), anyString());
    }

    /** 12 頁、每批 5 頁：分 3 批呼叫引擎，合併後完成。 */
    @Test
    void parsesPdfInBatchesAndCompletes() throws IOException {
        claim(null, 0, pdf(12));

        assertThat(worker.runOnce()).isTrue();

        assertThat(parser.ranges).containsExactly("1-5", "6-10", "11-12");
        verify(tx).planPages(ID, 12);
        ArgumentCaptor<UnifiedDoc> merged = ArgumentCaptor.forClass(UnifiedDoc.class);
        verify(tx).complete(eq(ID), merged.capture());
        assertThat(merged.getValue().pageCount()).isEqualTo(12);
        verify(tx, never()).fail(any(), anyString());
    }

    /** 公式轉錄：PDF 合併後、完成前呼叫一次，拿到原檔與任務 id，結果就是存進去的文件。 */
    @Test
    void formulaStepRunsOnMergedPdf() throws IOException {
        byte[] content = pdf(7);
        claim(null, 0, content);
        List<Integer> seenPages = new ArrayList<>();
        worker.setFormulas((doc, pdf, taskId) -> {
            seenPages.add(doc.pageCount());
            assertThat(pdf).isEqualTo(content);
            assertThat(taskId).isEqualTo(ID);
            return doc.withIssues(List.of(new io.docrefinery.core.doc.ParseIssue("formula", "x", 1)));
        });

        worker.runOnce();

        assertThat(seenPages).containsExactly(7);
        ArgumentCaptor<UnifiedDoc> merged = ArgumentCaptor.forClass(UnifiedDoc.class);
        verify(tx).complete(eq(ID), merged.capture());
        assertThat(merged.getValue().issues()).extracting(io.docrefinery.core.doc.ParseIssue::component)
                .contains("formula");
    }

    /** 非 PDF 不轉錄公式（沒有可截圖的頁面）。 */
    @Test
    void formulaStepSkippedForNonPdf() {
        claim(null, 0, "PK docx".getBytes(StandardCharsets.US_ASCII));
        parser.wholeDocPages = 2;
        List<UUID> calls = new ArrayList<>();
        worker.setFormulas((doc, pdf, taskId) -> {
            calls.add(taskId);
            return doc;
        });

        worker.runOnce();

        assertThat(calls).isEmpty();
        verify(tx).complete(eq(ID), any());
    }

    /** 重試：已完成 5 頁且已有 1 批，從第 6 頁續跑、批次序號接 1。 */
    @Test
    void resumesFromCompletedBatches() throws IOException {
        savedBatches.add(UnifiedDocJson.write(doc(1, 5)));
        claim(12, 5, pdf(12));
        when(tx.batchCount(ID)).thenReturn(1);

        worker.runOnce();

        assertThat(parser.ranges).containsExactly("6-10", "11-12");
        verify(tx).saveBatch(eq(ID), eq(1), eq(new PageRange(6, 10)), anyString());
        verify(tx, never()).planPages(any(), any());
        verify(tx).complete(eq(ID), any());
    }

    /** 非 PDF：不分批，整份一次解析。 */
    @Test
    void nonPdfIsParsedWhole() {
        claim(null, 0, "PK docx".getBytes(StandardCharsets.US_ASCII));
        parser.wholeDocPages = 3;

        worker.runOnce();

        assertThat(parser.ranges).containsExactly("all");
        verify(tx).planPages(ID, null);
        verify(tx).saveBatch(eq(ID), eq(0), eq(new PageRange(1, 3)), anyString());
        verify(tx).complete(eq(ID), any());
    }

    /** 引擎失敗：記錄失敗（由交易層決定重試或 FAILED），不呼叫 complete。 */
    @Test
    void engineFailureIsRecorded() throws IOException {
        claim(null, 0, pdf(12));
        parser.failOn = "6-10";

        worker.runOnce();

        assertThat(parser.ranges).containsExactly("1-5", "6-10");
        verify(tx).fail(eq(ID), org.mockito.ArgumentMatchers.contains("逾時"));
        verify(tx, never()).complete(any(), any());
    }

    /** 引擎回傳的內嵌圖片在存批次前就移到物件儲存，批次 JSON 不含 base64。 */
    @Test
    void imagesAreOffloadedBeforeBatchIsSaved() throws IOException {
        claim(null, 0, pdf(2));
        parser.withImage = true;

        worker.runOnce();

        verify(store).put(eq("images/sha/p1-0.png"), any(), eq("image/png"));
        assertThat(savedBatches).isNotEmpty().allSatisfy(json -> {
            assertThat(json).doesNotContain(RecordingParser.IMAGE_BASE64);
            assertThat(json).contains("images/sha/p1-0.png");
        });
    }

    /** 掃描頁（沒有文字層；測試用的空白 PDF 每頁都是）上的 OCR 簡體字轉成繁體。 */
    @Test
    void convertsSimplifiedOcrTextOnScannedPages() throws IOException {
        claim(null, 0, pdf(2));
        parser.withSimplified = true;

        worker.runOnce();

        assertThat(savedBatches).isNotEmpty().allSatisfy(json -> {
            assertThat(json).contains("年齡別人數").doesNotContain("年龄别人数");
        });
    }

    /** 設定關閉時不轉換。 */
    @Test
    void conversionCanBeDisabled() throws IOException {
        worker = new ParseWorker(tx, store, parser, new ImageOffloader(store), false);
        claim(null, 0, pdf(2));
        parser.withSimplified = true;

        worker.runOnce();

        assertThat(savedBatches).allSatisfy(json -> assertThat(json).contains("年龄别人数"));
    }

    @Test
    void missingSourceObjectIsRecordedAsFailure() {
        when(tx.claimNext()).thenReturn(Optional.of(claimed(null, 0)));
        when(store.get("sources/sha")).thenReturn(Optional.empty());

        worker.runOnce();

        verify(tx).fail(eq(ID), org.mockito.ArgumentMatchers.contains("原始檔"));
    }

    @Test
    void returnsFalseWhenNothingToDo() {
        when(tx.claimNext()).thenReturn(Optional.empty());

        assertThat(worker.runOnce()).isFalse();
    }

    /**
     * 逐頁決定 OCR：全頁影像＋隱藏文字層的頁不 OCR（用文字層，雙欄順序才正確），只有影像的頁 OCR；
     * 同一批內依旗標拆成連續的子段分別送引擎、分別存批次。
     */
    @Test
    void routesOcrPerPageAndSplitsBatch() throws IOException {
        claim(null, 0, scannedPdf(true, true, false));

        assertThat(worker.runOnce()).isTrue();

        assertThat(parser.ranges).containsExactly("1-2", "3-3");
        assertThat(parser.ocrFlags).containsExactly(false, true);
        verify(tx).saveBatch(eq(ID), eq(0), eq(new PageRange(1, 2)), anyString());
        verify(tx).saveBatch(eq(ID), eq(1), eq(new PageRange(3, 3)), anyString());
    }

    /** 空白頁（沒有影像、沒有文字）照舊 OCR，批次不拆。 */
    @Test
    void blankPagesKeepOcrAndBatches() throws IOException {
        claim(null, 0, pdf(7));

        worker.runOnce();

        assertThat(parser.ranges).containsExactly("1-5", "6-7");
        assertThat(parser.ocrFlags).containsOnly(true);
    }

    /** 每頁都是全頁影像；hiddenText 為 true 的頁另有隱藏文字層（USPTO 專利掃描檔的樣子）。 */
    private static byte[] scannedPdf(boolean... hiddenText) throws IOException {
        try (PDDocument d = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject img =
                    org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory.createFromImage(d,
                            new java.awt.image.BufferedImage(100, 130, java.awt.image.BufferedImage.TYPE_INT_RGB));
            for (boolean text : hiddenText) {
                PDPage page = new PDPage();
                d.addPage(page);
                try (org.apache.pdfbox.pdmodel.PDPageContentStream cs =
                        new org.apache.pdfbox.pdmodel.PDPageContentStream(d, page)) {
                    cs.drawImage(img, 0, 0, page.getMediaBox().getWidth(), page.getMediaBox().getHeight());
                    if (text) {
                        cs.beginText();
                        cs.setFont(new org.apache.pdfbox.pdmodel.font.PDType1Font(
                                org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.HELVETICA), 8);
                        cs.setRenderingMode(org.apache.pdfbox.pdmodel.graphics.state.RenderingMode.NEITHER);
                        cs.newLineAtOffset(20, 700);
                        cs.showText("The monitoring of glucose is particularly important. ".repeat(8));
                        cs.endText();
                    }
                }
            }
            d.save(out);
            return out.toByteArray();
        }
    }

    private void claim(Integer totalPages, int pagesDone, byte[] content) {
        when(tx.claimNext()).thenReturn(Optional.of(claimed(totalPages, pagesDone)));
        when(store.get("sources/sha")).thenReturn(Optional.of(content));
    }

    private static ClaimedTask claimed(Integer totalPages, int pagesDone) {
        return new ClaimedTask(ID, "default", "a.pdf", "sha", "application/pdf", "sources/sha", 5, totalPages,
                pagesDone, 1);
    }

    private static byte[] pdf(int pages) throws IOException {
        try (PDDocument d = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int i = 0; i < pages; i++) {
                d.addPage(new PDPage());
            }
            d.save(out);
            return out.toByteArray();
        }
    }

    private static UnifiedDoc doc(int first, int last) {
        return new UnifiedDoc(UnifiedDoc.CURRENT_SCHEMA_VERSION, "a.pdf", "sha", new EngineInfo("fake", null),
                Instant.now(), IntStream.rangeClosed(first, last).mapToObj(n -> new Page(n, null, null, List.of()))
                .toList());
    }

    /** 假引擎：記錄每次呼叫的頁範圍，可指定在某範圍失敗。 */
    static final class RecordingParser implements ParserAdapter {
        final List<String> ranges = new ArrayList<>();
        /** 每次呼叫的 OCR 旗標。 */
        final List<Boolean> ocrFlags = new ArrayList<>();
        /** 假圖片內容的 base64（"PNG"）。 */
        static final String IMAGE_BASE64 = "UE5H";
        String failOn;
        int wholeDocPages = 1;
        /** 是否在每批第一頁附一張內嵌圖片。 */
        boolean withImage;
        /** 每頁附一段簡體字文字（模擬 RapidOCR 的輸出）。 */
        boolean withSimplified;

        @Override
        public String engineName() {
            return "fake";
        }

        @Override
        public UnifiedDoc parse(ParseSource source, ParseOptions options) {
            String range = options.hasPageRange() ? options.firstPage() + "-" + options.lastPage() : "all";
            ranges.add(range);
            ocrFlags.add(options.ocr());
            if (range.equals(failOn)) {
                throw new ParserException("fake", "第 6 頁起逾時");
            }
            UnifiedDoc doc = options.hasPageRange() ? doc(options.firstPage(), options.lastPage()) : doc(1, wholeDocPages);
            if (withSimplified) {
                doc = new UnifiedDoc(doc.schemaVersion(), doc.sourceName(), doc.sourceSha256(), doc.engine(),
                        doc.parsedAt(), doc.pages().stream().map(p -> new Page(p.pageNo(), null, null, List.of(
                        new io.docrefinery.core.doc.TextBlock("t", p.pageNo(), null, false,
                                io.docrefinery.core.doc.TextRole.PARAGRAPH, "年龄别人数", null)))).toList());
            }
            if (!withImage) {
                return doc;
            }
            List<Page> pages = new ArrayList<>(doc.pages());
            Page first = pages.getFirst();
            pages.set(0, new Page(first.pageNo(), null, null, List.of(new io.docrefinery.core.doc.ImageBlock(
                    "#/pictures/0", first.pageNo(), null, false, "image/png", IMAGE_BASE64, null, null))));
            return new UnifiedDoc(doc.schemaVersion(), doc.sourceName(), doc.sourceSha256(), doc.engine(),
                    doc.parsedAt(), pages);
        }
    }
}
