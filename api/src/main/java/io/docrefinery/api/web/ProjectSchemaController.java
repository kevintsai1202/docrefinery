package io.docrefinery.api.web;

import io.docrefinery.api.project.ProjectSchemaService;
import io.docrefinery.api.project.ProjectSchemaService.SchemaView;
import io.docrefinery.storage.schema.CategoryRow;
import io.docrefinery.storage.schema.DimensionRow;
import io.docrefinery.storage.schema.SchemaAudit;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * 專案的表格種類與維度（M3 階段 A）：查詢、整批修改、套用領域範本、修改紀錄。
 * GET 的回應也是之後 MCP「列出可查的表格種類與維度」的內容。
 */
@RestController
@RequestMapping("/api/v1/projects/{id}/schema")
public class ProjectSchemaController {

    private final ProjectSchemaService schema;

    public ProjectSchemaController(ProjectSchemaService schema) {
        this.schema = schema;
    }

    /** 專案的表格種類、維度與標準值。 */
    @GetMapping
    public SchemaView get(@PathVariable UUID id) {
        return schema.get(id).orElseThrow(() -> notFound(id));
    }

    /** 整批取代表格種類（依代碼保留既有項目，清單沒有的刪除）。 */
    @PutMapping("/categories")
    public SchemaView replaceCategories(@PathVariable UUID id, @RequestBody List<CategoryRow> categories,
                                        @RequestParam(required = false) String actor) {
        return schema.replaceCategories(id, categories, actor).orElseThrow(() -> notFound(id));
    }

    /** 整批取代維度與標準值。 */
    @PutMapping("/dimensions")
    public SchemaView replaceDimensions(@PathVariable UUID id, @RequestBody List<DimensionRow> dimensions,
                                        @RequestParam(required = false) String actor) {
        return schema.replaceDimensions(id, dimensions, actor).orElseThrow(() -> notFound(id));
    }

    /** 套用領域範本：補上範本有、專案沒有的項目，既有項目不覆蓋。 */
    @PostMapping("/apply-template")
    public SchemaView applyTemplate(@PathVariable UUID id, @RequestParam(required = false) String actor) {
        return schema.applyTemplate(id, actor)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "專案不存在或沒有領域：" + id));
    }

    /** 定義的修改紀錄，新到舊。 */
    @GetMapping("/history")
    public List<SchemaAudit> history(@PathVariable UUID id) {
        schema.get(id).orElseThrow(() -> notFound(id));
        return schema.history(id);
    }

    /** 輸入不合法（代碼、名稱、同義詞衝突、改制目標不存在…）：400，訊息可直接顯示。 */
    @org.springframework.web.bind.annotation.ExceptionHandler(
            io.docrefinery.api.project.ProjectService.InvalidInputException.class)
    org.springframework.http.ResponseEntity<org.springframework.http.ProblemDetail> invalid(
            io.docrefinery.api.project.ProjectService.InvalidInputException e) {
        return org.springframework.http.ResponseEntity.badRequest()
                .body(org.springframework.http.ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage()));
    }

    private static ResponseStatusException notFound(UUID id) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到專案：" + id);
    }
}
