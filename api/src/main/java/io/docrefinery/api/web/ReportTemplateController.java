package io.docrefinery.api.web;

import io.docrefinery.storage.report.ReportTemplateStore;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/** 報告樣板的 API：列出專案可用的樣板（全域＋專案自己的，同 key 專案優先）。新增與修改在樣板編輯器那一期。 */
@RestController
@RequestMapping("/api/v1/report-templates")
public class ReportTemplateController {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ReportTemplateStore store;

    public ReportTemplateController(ReportTemplateStore store) {
        this.store = store;
    }

    @GetMapping
    public List<Map<String, Object>> list(@RequestParam(required = false) UUID project) {
        return store.list(project).stream().map(r -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.id());
            m.put("projectId", r.projectId());
            m.put("key", r.key());
            m.put("name", r.name());
            m.put("description", r.description());
            m.put("match", JSON.readTree(r.matchJson()));
            m.put("spec", JSON.readTree(r.specJson()));
            m.put("builtin", r.builtin());
            m.put("updatedAt", r.updatedAt());
            return m;
        }).toList();
    }
}
