package io.docrefinery.api.web;

import io.docrefinery.api.document.DocumentViewService;
import io.docrefinery.api.settings.RuntimeSettings;
import io.docrefinery.api.table.TableAlignWorker;
import io.docrefinery.core.doc.TableBlock;
import io.docrefinery.core.doc.TableCell;
import io.docrefinery.core.profile.TableRules;
import io.docrefinery.pipeline.table.NormalizedFact;
import io.docrefinery.pipeline.table.NormalizedTable;
import io.docrefinery.pipeline.table.TableNormalizer;
import io.docrefinery.pipeline.table.TableNumbers;
import io.docrefinery.storage.document.DocumentRef;
import io.docrefinery.storage.project.ProjectRepository;
import io.docrefinery.storage.table.FactDetail;
import io.docrefinery.storage.table.FactRow;
import io.docrefinery.storage.table.TableDetail;
import io.docrefinery.storage.table.TableFactStore;
import io.docrefinery.storage.table.TableView;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * 表格入庫結果查詢與人工修正（M3）：文件的表格清單（含分類、驗證問題）、單一表格明細與事實修正。
 * 跨檔彙總請直接以 SQL 查 v_table_fact 或 v_fact_&lt;領域&gt;。
 */
@RestController
@RequestMapping("/api/v1")
public class TableController {

    /** 表格與事實存取元件。 */
    private final TableFactStore store;
    /** 解析結果檢視服務（讀取與更新原始二維表格結構）。 */
    private DocumentViewService views;
    /** 表格維度與單位對齊背景處理器（修正儲存後立即觸發重新對齊）。 */
    private TableAlignWorker alignWorker;
    /** 專案存取（取得領域代號以套用表格正規化規則）。 */
    private ProjectRepository projects;
    /** 執行期設定（取得領域表格規則）。 */
    private RuntimeSettings settings;

    public TableController(TableFactStore store) {
        this.store = store;
    }

    @Autowired(required = false)
    void setDependencies(DocumentViewService views, TableAlignWorker alignWorker,
                         ProjectRepository projects, RuntimeSettings settings) {
        this.views = views;
        this.alignWorker = alignWorker;
        this.projects = projects;
        this.settings = settings;
    }

    /** 文件的表格入庫狀態與表格清單。 */
    @GetMapping("/documents/{id}/tables")
    public Map<String, Object> tables(@PathVariable UUID id) {
        Map<String, Object> status = store.status(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到文件：" + id));
        Map<String, Object> out = new LinkedHashMap<>(status);
        List<TableView> tables = store.tables(id);
        out.put("tables", tables);
        return out;
    }

    /** 單一表格的事實（一格一筆）。 */
    @GetMapping("/tables/{id}/facts")
    public List<FactRow> facts(@PathVariable UUID id) {
        return store.facts(id);
    }

    /**
     * 單一表格完整檢視回應（包含表格詮釋資料、原始二維表格網格與結構化事實明細）。
     *
     * @param table    表格詮釋資料與問題清單
     * @param rawTable 原始二維表格結構（若找得到對應區塊）
     * @param facts    結構化事實明細（含對齊結果）
     * @param summary  表格摘要 JSON（程式計算；尚未產生為 null）
     */
    public record TableFullView(
            TableDetail table,
            DocumentViewService.RawTableAttachment rawTable,
            List<FactDetail> facts,
            tools.jackson.databind.JsonNode summary) {
    }

    private static final tools.jackson.databind.json.JsonMapper SUMMARY_JSON =
            tools.jackson.databind.json.JsonMapper.builder().build();

    /** 表格摘要 JSON。 */
    private tools.jackson.databind.JsonNode summary(UUID tableId) {
        return store.summary(tableId).map(SUMMARY_JSON::readTree).orElse(null);
    }

    /**
     * 取得單一表格的完整資訊（供檢視器顯示與編輯表格資料）。
     *
     * @param id 表格 id
     * @return 表格詮釋資料、原始二維網格與事實明細
     */
    @GetMapping("/tables/{id}")
    public TableFullView tableDetail(@PathVariable UUID id) {
        TableDetail detail = store.tableDetail(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到表格：" + id));
        DocumentViewService.RawTableAttachment rawTable = null;
        if (views != null && detail.parsedId() != null) {
            rawTable = views.findRawTable(detail.parsedId(), detail.documentId(), detail.sourceName(),
                    detail.pageNo(), detail.blockId()).orElse(null);
        }
        List<FactDetail> facts = store.factDetails(id);
        return new TableFullView(detail, rawTable, facts, summary(id));
    }

    /**
     * 人工修正單一事實儲存格的輸入格式。
     *
     * @param rowNo     列號（0 起）
     * @param colNo     欄號（0 起）
     * @param rowLabels 列標籤路徑
     * @param colLabels 欄標籤路徑
     * @param period    期間（例如 2024 或 2024-05）
     * @param unit      單位
     * @param value     數值（若為 null 且 raw 有填數字，後端會自動嘗試解析）
     * @param raw       原始文字
     * @param valid     是否有效
     * @param issue     驗證問題說明
     */
    public record FactEditInput(
            int rowNo,
            int colNo,
            List<String> rowLabels,
            List<String> colLabels,
            String period,
            String unit,
            BigDecimal value,
            String raw,
            Boolean valid,
            String issue) {
    }

    /**
     * 人工修正表格與事實明細的請求本體。
     *
     * @param title        修正後的表名
     * @param unit         修正後的表格單位
     * @param tableType    修正後的表格版面類型
     * @param categoryCode 修正後的專案表格種類代碼
     * @param needsReview  是否仍待人工確認
     * @param grid         二維表格直接編輯後的字串網格（若提供且 facts 為 null，後端自動依二維網格重新計算 facts）
     * @param facts        修正後的事實清單
     */
    public record UpdateTableRequest(
            String title,
            String unit,
            String tableType,
            String categoryCode,
            boolean needsReview,
            List<List<String>> grid,
            List<FactEditInput> facts) {
    }

    /**
     * 儲存人工修正後的表格詮釋資料、二維網格與事實明細，並立即觸發重新對齊（更新標準化數值與維度）。
     *
     * @param id   表格 id
     * @param body 修正內容
     * @return 更新並重新對齊後的完整表格檢視
     */
    @PutMapping("/tables/{id}")
    public TableFullView updateTable(@PathVariable UUID id, @RequestBody UpdateTableRequest body) {
        TableDetail existing = store.tableDetail(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到表格：" + id));

        String nextTitle = body.title() != null ? body.title() : existing.title();
        String nextUnit = body.unit() != null ? body.unit() : existing.unit();
        String nextType = body.tableType() != null ? body.tableType() : existing.tableType();
        String nextCat = body.categoryCode() != null ? body.categoryCode() : existing.categoryCode();

        // 若前端直接雙擊編輯了二維表格（grid），先同步更新 parsed_document 內的 TableBlock
        if (body.grid() != null && !body.grid().isEmpty() && views != null && existing.parsedId() != null) {
            views.updateRawTableGrid(existing.parsedId(), existing.documentId(), existing.sourceName(),
                    existing.pageNo(), existing.blockId(), nextTitle, body.grid());
        }

        List<FactRow> normalizedFacts = new ArrayList<>();
        if (body.facts() != null) {
            for (FactEditInput in : body.facts()) {
                List<String> rLabels = in.rowLabels() == null ? List.of()
                        : in.rowLabels().stream().map(String::strip).filter(s -> !s.isEmpty()).toList();
                List<String> cLabels = in.colLabels() == null ? List.of()
                        : in.colLabels().stream().map(String::strip).filter(s -> !s.isEmpty()).toList();
                String raw = in.raw() == null ? "" : in.raw().strip();
                BigDecimal val = in.value();
                if (val == null && !raw.isEmpty()) {
                    val = TableNumbers.parse(raw);
                }
                if (raw.isEmpty() && val != null) {
                    raw = val.toPlainString();
                }
                boolean valid = in.valid() != null ? in.valid() : (val != null || raw.isEmpty());
                String period = (in.period() == null || in.period().isBlank()) ? null : in.period().strip();
                String unit = (in.unit() == null || in.unit().isBlank())
                        ? (nextUnit == null || nextUnit.isBlank() ? existing.unit() : nextUnit.strip())
                        : in.unit().strip();
                String issue = (in.issue() == null || in.issue().isBlank()) ? null : in.issue().strip();
                normalizedFacts.add(new FactRow(
                        Math.max(0, in.rowNo()),
                        Math.max(0, in.colNo()),
                        rLabels,
                        cLabels,
                        period,
                        unit,
                        val,
                        raw,
                        valid,
                        issue));
            }
        } else if (body.grid() != null && !body.grid().isEmpty()) {
            // 使用者在二維表格進行 inline edit 後儲存：由 TableNormalizer 自動將最新二維網格正規化為事實清單
            normalizedFacts = extractFactsFromGrid(existing, nextTitle, nextUnit, body.grid());
        }

        store.updateTableAndFacts(id, nextTitle, nextUnit, nextType, nextCat, body.needsReview(), normalizedFacts)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到表格：" + id));

        // 立即執行一次對齊 worker，讓修正後的標籤與數值馬上同步到 std_value、dimensions 與 indicator
        if (alignWorker != null) {
            try {
                alignWorker.runOnce();
            } catch (RuntimeException ignored) {
                // 背景對齊若失敗不影響人工儲存結果
            }
        }
        return tableDetail(id);
    }

    /**
     * 未入庫原始表格（例如預設專案）的二維網格直接編輯請求本體。
     *
     * @param pageNo  所在頁碼（1 起）
     * @param blockId 引擎原始區塊 id
     * @param caption 表格標題
     * @param grid    修正後的二維字串陣列
     */
    public record UpdateRawTableRequest(
            int pageNo,
            String blockId,
            String caption,
            List<List<String>> grid) {
    }

    /**
     * 儲存未入庫原始表格（例如預設專案）的二維網格 inline 修正結果。
     *
     * @param documentId 文件 id
     * @param body       修正後的頁碼、區塊 id、標題與二維網格
     * @return 更新後的原始表格區塊
     */
    @PutMapping("/documents/{documentId}/raw-tables")
    public DocumentViewService.RawTableAttachment updateRawTable(
            @PathVariable UUID documentId,
            @RequestBody UpdateRawTableRequest body) {
        if (views == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "檢視服務未啟用");
        }
        DocumentRef ref = views.ref(documentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到文件：" + documentId));
        if (ref.parsedDocumentId() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "文件尚未解析完成：" + documentId);
        }
        return views.updateRawTableGrid(ref.parsedDocumentId(), documentId, null,
                        body.pageNo(), body.blockId(), body.caption(), body.grid())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "找不到指定的表格區塊：" + body.blockId()));
    }

    /** 將二維字串網格透過 TableNormalizer 轉換為 FactRow 清單。 */
    private List<FactRow> extractFactsFromGrid(TableDetail existing, String title, String unit,
                                               List<List<String>> grid) {
        int numRows = grid.size();
        int numCols = grid.stream().mapToInt(List::size).max().orElse(0);
        List<TableCell> cells = new ArrayList<>();
        for (int r = 0; r < numRows; r++) {
            List<String> row = grid.get(r);
            for (int c = 0; c < numCols; c++) {
                String txt = (c < row.size() && row.get(c) != null) ? row.get(c) : "";
                cells.add(new TableCell(r, c, 1, 1, txt, r < Math.max(1, existing.headerRows()),
                        c < Math.max(1, existing.labelCols())));
            }
        }
        TableBlock tb = new TableBlock(existing.blockId(), existing.pageNo(), null, false,
                numRows, numCols, cells, title, null);
        TableRules rules = TableRules.NONE;
        if (projects != null && settings != null && existing.projectId() != null) {
            String domain = projects.findById(existing.projectId()).map(p -> p.getDomain()).orElse(null);
            if (domain != null) {
                rules = settings.tableRules(domain, existing.projectId());
            }
        }
        List<String> ctx = new ArrayList<>();
        if (title != null && !title.isBlank()) {
            ctx.add(title);
        }
        if (unit != null && !unit.isBlank()) {
            ctx.add("單位：" + unit);
        }
        NormalizedTable nt = new TableNormalizer(rules).normalize(tb, ctx);
        String fallbackUnit = (unit != null && !unit.isBlank()) ? unit.strip() : nt.unit();
        List<FactRow> out = new ArrayList<>();
        for (NormalizedFact f : nt.facts()) {
            String fUnit = (f.unit() != null && !f.unit().isBlank()) ? f.unit() : fallbackUnit;
            out.add(new FactRow(f.row(), f.col(), f.rowLabels(), f.colLabels(), f.period(), fUnit,
                    f.value(), f.raw(), f.valid(), f.issue()));
        }
        return out;
    }
}
