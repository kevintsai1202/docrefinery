package io.docrefinery.pipeline.formula;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.core.doc.BBox;
import io.docrefinery.core.doc.Block;
import io.docrefinery.core.doc.Page;
import io.docrefinery.core.doc.TextBlock;
import io.docrefinery.core.doc.TextRole;
import io.docrefinery.core.doc.UnifiedDoc;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 公式看圖轉 LaTeX：docling 認出公式區塊但文字為空（2026-11-09 實測 bsmi-103 第 7～8 頁），
 * 截圖給 LLM 轉成 LaTeX，再以程式驗證（括號平衡、區域文字層的數字都要出現）；不通過保留原文並記問題。
 */
class FormulaTranscriberTest {

    private static final BBox BOX = new BBox(0.2, 0.3, 0.8, 0.4);

    private static TextBlock formula(String id, String text) {
        return new TextBlock(id, 1, BOX, false, TextRole.FORMULA, text, null);
    }

    private static UnifiedDoc doc(Block... blocks) {
        return new UnifiedDoc(UnifiedDoc.CURRENT_SCHEMA_VERSION, "a.pdf", "sha", null, null,
                List.of(new Page(1, null, null, List.of(blocks))));
    }

    /** 假的 PDF 來源：區域文字層固定，截圖回傳區塊 id 的位元組（讓假 LLM 分辨是哪一塊）。 */
    private static FormulaTranscriber.Source source(List<String> regionLines) {
        return new FormulaTranscriber.Source() {
            @Override
            public List<String> lines(int pageNo, BBox box) {
                return regionLines;
            }

            @Override
            public byte[] crop(int pageNo, BBox box) {
                return new byte[] {1, 2, 3};
            }
        };
    }

    /** 假 LLM：依呼叫順序回傳答案，並記錄呼叫次數。 */
    private static final class FakeLlm implements FormulaTranscriber.Llm {
        final List<String> answers;
        int calls;

        FakeLlm(String... answers) {
            this.answers = new ArrayList<>(List.of(answers));
        }

        @Override
        public String image(String prompt, byte[] png, String correlationId) {
            calls++;
            return answers.remove(0);
        }
    }

    private static TextBlock first(UnifiedDoc d) {
        return d.textBlocks().getFirst();
    }

    @Test
    void 空白公式區塊換成LaTeX_去掉程式碼框與錢字號() {
        FakeLlm llm = new FakeLlm("```latex\n$$SS = \\frac{Z^2 p(1-p)}{e^2}$$\n```");
        UnifiedDoc out = new FormulaTranscriber().transcribe(doc(formula("f1", "")), source(List.of()), llm, "t");
        assertThat(first(out).text()).isEqualTo("SS = \\frac{Z^2 p(1-p)}{e^2}");
        assertThat(first(out).role()).isEqualTo(TextRole.FORMULA);
        assertThat(out.issues()).isEmpty();
    }

    @Test
    void 已經是LaTeX的不送() {
        FakeLlm llm = new FakeLlm();
        UnifiedDoc in = doc(formula("f1", "r = a / b"), formula("f2", "\\sum_{i=1}^n x_i"));
        UnifiedDoc out = new FormulaTranscriber().transcribe(in, source(List.of()), llm, "t");
        assertThat(llm.calls).isZero();
        assertThat(out.textBlocks()).extracting(TextBlock::text).containsExactly("r = a / b", "\\sum_{i=1}^n x_i");
    }

    @Test
    void 區域文字層的數字沒出現_不採用並記問題() {
        FakeLlm llm = new FakeLlm("n = \\frac{1.96^2 \\cdot 0.25}{0.05^2}");
        UnifiedDoc out = new FormulaTranscriber().transcribe(doc(formula("f1", "")),
                source(List.of("n = 1.96 2 0.25 / 0.03 2")), llm, "t");
        assertThat(first(out).text()).isEmpty();
        assertThat(out.issues()).singleElement().satisfies(i -> {
            assertThat(i.component()).isEqualTo("formula");
            assertThat(i.pageNo()).isEqualTo(1);
            assertThat(i.message()).contains("0.03");
        });
    }

    @Test
    void 數字都在就採用() {
        FakeLlm llm = new FakeLlm("n = \\frac{1.96^2 \\cdot 0.25}{0.05^2}");
        UnifiedDoc out = new FormulaTranscriber().transcribe(doc(formula("f1", "")),
                source(List.of("n = 1.96 2 0.25 / 0.05 2")), llm, "t");
        assertThat(first(out).text()).startsWith("n = \\frac");
    }

    @Test
    void 括號不平衡_NONE_或整段說明文字都不採用() {
        for (String bad : List.of("\\frac{a}{b", "NONE", "這是一段說明文字，不是公式。", "")) {
            UnifiedDoc out = new FormulaTranscriber().transcribe(doc(formula("f1", "")), source(List.of()),
                    new FakeLlm(bad), "t");
            assertThat(first(out).text()).as(bad).isEmpty();
            assertThat(out.issues()).as(bad).hasSize(1);
        }
    }

    @Test
    void 中文放在text內可以() {
        FakeLlm llm = new FakeLlm("\\text{樣本數} = \\frac{N}{1 + N e^2}");
        UnifiedDoc out = new FormulaTranscriber().transcribe(doc(formula("f1", "")), source(List.of()), llm, "t");
        assertThat(first(out).text()).isEqualTo("\\text{樣本數} = \\frac{N}{1 + N e^2}");
    }

    @Test
    void 非公式區塊與沒有版面框的公式不動() {
        TextBlock para = new TextBlock("p", 1, BOX, false, TextRole.PARAGRAPH, "", null);
        TextBlock noBox = new TextBlock("f", 1, null, false, TextRole.FORMULA, "", null);
        FakeLlm llm = new FakeLlm();
        UnifiedDoc out = new FormulaTranscriber().transcribe(doc(para, noBox), source(List.of()), llm, "t");
        assertThat(llm.calls).isZero();
        assertThat(out).isEqualTo(doc(para, noBox));
    }

    @Test
    void LLM呼叫失敗只記問題_不中斷() {
        FormulaTranscriber.Llm boom = (p, png, c) -> {
            throw new IllegalStateException("timeout");
        };
        UnifiedDoc out = new FormulaTranscriber().transcribe(doc(formula("f1", "")), source(List.of()), boom, "t");
        assertThat(first(out).text()).isEmpty();
        assertThat(out.issues()).singleElement().satisfies(i -> assertThat(i.message()).contains("timeout"));
        assertThat(Map.of()).isEmpty();
    }
}
