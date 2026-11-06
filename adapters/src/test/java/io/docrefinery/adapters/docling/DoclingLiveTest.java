package io.docrefinery.adapters.docling;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.core.doc.TableBlock;
import io.docrefinery.core.doc.UnifiedDoc;
import io.docrefinery.core.doc.UnifiedDocJson;
import io.docrefinery.core.parse.ParseOptions;
import io.docrefinery.core.parse.ParseSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * 對本機 docling-serve 的實際整合測試（M1 驗收用）。
 *
 * <p>只在設定環境變數 {@code DOCLING_URL} 時執行，例如（PowerShell 7）：
 * <pre>
 * $env:DOCLING_URL = 'http://localhost:5001'
 * mvn -pl adapters -am test "-Dtest=DoclingLiveTest" "-Dsurefire.failIfNoSpecifiedTests=false"
 * </pre>
 * 樣本 PDF 需先依 samples/README.md 下載。每頁的 UnifiedDoc 會寫到
 * {@code adapters/target/m1-output/}，供人工檢查表格辨識品質。
 */
@EnabledIfEnvironmentVariable(named = "DOCLING_URL", matches = ".+")
class DoclingLiveTest {

    /** 樣本檔位置（相對於 adapters 模組目錄）。 */
    private static final Path SAMPLE = Path.of("..", "samples", "raw", "114-manpower-utilization-survey.pdf");
    private static final Path OUTPUT_DIR = Path.of("target", "m1-output");

    /**
     * 第 16 頁：摘要表（表1，61 列）；第 26 頁：統計表（中英對照、多層欄標題）。
     * 期望列數、欄數的下限是保守值，用來抓「表格沒被辨識」或「被切成碎片」的退化。
     */
    @ParameterizedTest(name = "第 {0} 頁")
    @CsvSource({"16, 40, 5", "26, 20, 5"})
    void parsesSamplePageWithTable(int page, int minRows, int minCols) throws IOException {
        Assumptions.assumeTrue(Files.exists(SAMPLE), "找不到樣本 PDF：" + SAMPLE.toAbsolutePath());
        DoclingAdapter adapter = DoclingAdapter.create(DoclingSettings.defaults(System.getenv("DOCLING_URL")));

        UnifiedDoc doc = adapter.parse(new ParseSource(SAMPLE.getFileName().toString(), Files.readAllBytes(SAMPLE)),
                ParseOptions.pages(page, page));

        Files.createDirectories(OUTPUT_DIR);
        Files.writeString(OUTPUT_DIR.resolve("p" + page + ".unified.json"), UnifiedDocJson.writePretty(doc));

        assertThat(doc.engine().version()).isNotBlank();
        assertThat(doc.pages()).extracting(p -> p.pageNo()).containsExactly(page);
        assertThat(doc.tables()).isNotEmpty();
        TableBlock largest = doc.tables().stream()
                .max((a, b) -> Integer.compare(a.numRows() * a.numCols(), b.numRows() * b.numCols()))
                .orElseThrow();
        assertThat(largest.numRows()).isGreaterThanOrEqualTo(minRows);
        assertThat(largest.numCols()).isGreaterThanOrEqualTo(minCols);
        // 文字層正確解碼成中文
        assertThat(doc.textBlocks()).anySatisfy(t -> assertThat(t.text()).containsPattern("\\p{IsHan}"));
    }
}
