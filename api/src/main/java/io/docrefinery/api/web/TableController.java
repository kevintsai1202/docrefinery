package io.docrefinery.api.web;

import io.docrefinery.storage.table.FactRow;
import io.docrefinery.storage.table.TableFactStore;
import io.docrefinery.storage.table.TableView;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * 表格入庫結果查詢（M3）：文件的表格清單（含分類、驗證問題）與單一表格的事實。
 * 跨檔彙總請直接以 SQL 查 v_table_fact 或 v_fact_&lt;領域&gt;。
 */
@RestController
@RequestMapping("/api/v1")
public class TableController {

    private final TableFactStore store;

    public TableController(TableFactStore store) {
        this.store = store;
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
}
