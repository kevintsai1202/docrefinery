package io.docrefinery.pipeline.figure;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.core.doc.Block;
import io.docrefinery.core.doc.EngineInfo;
import io.docrefinery.core.doc.ImageBlock;
import io.docrefinery.core.doc.Page;
import io.docrefinery.core.doc.TextBlock;
import io.docrefinery.core.doc.TextRole;
import io.docrefinery.core.doc.UnifiedDoc;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 用原文組圖說：從全文找「FIG. N is …」「圖 N 為 …」的圖式說明，配對到圖片（依圖說、圖內文字或同頁孤立數字的圖號），
 * 再加上圖片類型與圖內標示。結果寫回 ImageBlock.caption，檢視工具與切塊都用得到。
 */
class FigureCaptionEnricherTest {

    private final FigureCaptionEnricher enricher = new FigureCaptionEnricher();

    /** 專利：圖式頁在前、說明書的圖式說明在後（不同頁、不同批次），合併後配對。 */
    @Test
    void attachesSpecDescriptionToFigureByNumber() {
        UnifiedDoc doc = doc(
                page(1, image("i1", 1, "FIG. 2", List.of("42", "55"), "engineering_drawing")),
                page(2, image("i2", 2, null, List.of("LARGE", "RECEIVER"), "engineering_drawing"),
                        text("n", 2, TextRole.PARAGRAPH, "1")),
                page(3, text("s", 3, TextRole.PARAGRAPH, "BRIEF DESCRIPTION OF THE DRAWINGS FIG. 1 is a block "
                        + "diagram of one embodiment of an analyte monitor; FIG. 2 is a top view of one embodiment of "
                        + "an analyte sensor, according to the invention; FIGS. 3A and 3B are cross-sectional views.")));

        UnifiedDoc out = enricher.enrich(doc);

        ImageBlock fig2 = image(out, "i1");
        assertThat(fig2.caption()).startsWith("FIG. 2（工程圖）")
                .contains("FIG. 2 is a top view of one embodiment of an analyte sensor, according to the invention");
        assertThat(fig2.caption()).contains("圖內標示：42、55");
        // 沒有圖說的圖：用同頁孤立數字「1」當圖號
        ImageBlock fig1 = image(out, "i2");
        assertThat(fig1.caption()).startsWith("FIG. 1（工程圖）").contains("block diagram of one embodiment");
        // 其他區塊不變
        assertThat(out.pages().get(2).blocks().getFirst()).isEqualTo(doc.pages().get(2).blocks().getFirst());
    }

    /** 「FIGS. 3A and 3B are …」：同一句說明配給列出的每個圖號。 */
    @Test
    void pluralFigureSentenceAppliesToEach() {
        UnifiedDoc doc = doc(
                page(1, image("a", 1, "FIG. 3A", List.of(), null), image("b", 1, "FIG. 3B", List.of(), null)),
                page(2, text("s", 2, TextRole.PARAGRAPH, "FIGS. 3A and 3B are cross-sectional views of the sensor;")));

        UnifiedDoc out = enricher.enrich(doc);

        assertThat(image(out, "a").caption()).contains("FIGS. 3A and 3B are cross-sectional views of the sensor");
        assertThat(image(out, "b").caption()).contains("FIGS. 3A and 3B are cross-sectional views of the sensor");
    }

    /** 中文：「圖 1 為 …。」。 */
    @Test
    void chineseFigureSentence() {
        UnifiedDoc doc = doc(
                page(1, image("a", 1, "圖1", List.of(), "bar_chart")),
                page(2, text("s", 2, TextRole.PARAGRAPH, "圖1為本發明血糖量測裝置之方塊示意圖。圖2為感測器之剖面圖。")));

        assertThat(image(enricher.enrich(doc), "a").caption())
                .isEqualTo("圖1（長條圖）：圖1為本發明血糖量測裝置之方塊示意圖。");
    }

    /** 找不到圖式說明：保留原圖說，補上類型與圖內標示（政府報告的圖表）；沒有可補的資訊則不變。 */
    @Test
    void keepsCaptionWhenNoDescription() {
        UnifiedDoc doc = doc(page(1,
                image("a", 1, "圖1 失業者未接受就業機會之原因", List.of("待遇不符期望", "65.10%"), "bar_chart"),
                image("b", 1, null, List.of(), null)));

        UnifiedDoc out = enricher.enrich(doc);

        assertThat(image(out, "a").caption()).isEqualTo("圖1 失業者未接受就業機會之原因（長條圖）　圖內標示：待遇不符期望、65.10%");
        assertThat(image(out, "b").caption()).isNull();
    }

    /** 旋轉圖式頁 OCR 成倒序「20 FIG.」：圖說與同頁文字都能取得圖號。 */
    @Test
    void reversedFigureLabelFromRotatedOcr() {
        UnifiedDoc doc = doc(
                page(1, image("a", 1, "20 FIG.", List.of("45"), "engineering_drawing")),
                page(2, image("b", 2, null, List.of(), "engineering_drawing"), text("n", 2, TextRole.PARAGRAPH, "21 FIG.")),
                page(3, text("s", 3, TextRole.PARAGRAPH, "FIG. 20 is a perspective view of a housing; FIG. 21 is a side view.")));

        UnifiedDoc out = enricher.enrich(doc);

        assertThat(image(out, "a").caption()).contains("FIG. 20 is a perspective view of a housing");
        assertThat(image(out, "b").caption()).startsWith("FIG. 21（工程圖）").contains("FIG. 21 is a side view");
    }

    private static UnifiedDoc doc(Page... pages) {
        return new UnifiedDoc(UnifiedDoc.CURRENT_SCHEMA_VERSION, "t.pdf", "sha", new EngineInfo("t", "1"),
                Instant.EPOCH, List.of(pages));
    }

    private static Page page(int no, Block... blocks) {
        return new Page(no, null, null, List.of(blocks));
    }

    private static TextBlock text(String id, int page, TextRole role, String text) {
        return new TextBlock(id, page, null, false, role, text, null);
    }

    private static ImageBlock image(String id, int page, String caption, List<String> inner, String cls) {
        return new ImageBlock(id, page, null, false, "image/png", null, "images/x.png", caption, inner, cls,
                cls == null ? null : 0.9);
    }

    private static ImageBlock image(UnifiedDoc doc, String id) {
        return doc.images().stream().filter(i -> i.id().equals(id)).findFirst().orElseThrow();
    }
}
