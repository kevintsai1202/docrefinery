package io.docrefinery.api.web;

import io.docrefinery.api.config.AiProperties;
import io.docrefinery.api.config.DocrefineryProperties;
import io.docrefinery.api.project.ProjectService;
import io.docrefinery.api.settings.EffectiveSetting;
import io.docrefinery.api.settings.InvalidSettingException;
import io.docrefinery.api.settings.ReadOnlySettings;
import io.docrefinery.api.settings.RuntimeSettings;
import io.docrefinery.api.settings.UnknownSettingException;
import io.docrefinery.storage.setting.SettingAudit;
import java.util.List;
import java.util.UUID;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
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
 * 設定 API：可調參數（全域、專案覆寫、重設、修改紀錄與還原）與唯讀資訊（基礎設定、金鑰遮罩）。
 * 設定頁在 {@code /settings/index.html}。
 */
@RestController
@RequestMapping("/api/v1/settings")
public class SettingsController {

    private final RuntimeSettings settings;
    private final ProjectService projects;
    private final DocrefineryProperties props;
    private final AiProperties ai;
    private final Environment env;

    public SettingsController(RuntimeSettings settings, ProjectService projects, DocrefineryProperties props,
            AiProperties ai, Environment env) {
        this.settings = settings;
        this.projects = projects;
        this.props = props;
        this.ai = ai;
        this.env = env;
    }

    /**
     * 設定頁資料。
     *
     * @param settings 可調參數的生效值（含來源與說明）
     * @param readOnly 唯讀資訊（金鑰已遮罩）
     */
    public record SettingsView(List<EffectiveSetting> settings, List<ReadOnlySettings.Item> readOnly) {
    }

    /**
     * 修改輸入。
     *
     * @param value     新值
     * @param projectId 專案；不帶為全域
     * @param actor     修改者（目前沒有登入，由前端填寫）
     */
    public record SettingChange(String value, UUID projectId, String actor) {
    }

    /** 還原輸入。 */
    public record RevertRequest(String actor) {
    }

    /** 設定與唯讀資訊；帶 projectId 時顯示該專案的生效值（含覆寫）。 */
    @GetMapping
    public SettingsView get(@RequestParam(value = "projectId", required = false) UUID projectId) {
        checkProject(projectId);
        return new SettingsView(settings.effective(projectId), ReadOnlySettings.items(props, ai, env));
    }

    /** 設定值（全域或專案覆寫）。 */
    @PutMapping("/{key}")
    public List<EffectiveSetting> set(@PathVariable String key, @RequestBody SettingChange body) {
        checkProject(body.projectId());
        settings.set(key, body.projectId(), body.value(), body.actor());
        return settings.effective(body.projectId());
    }

    /** 重設為上一層的值（專案 → 全域；全域 → 設定檔預設）。 */
    @DeleteMapping("/{key}")
    public List<EffectiveSetting> reset(@PathVariable String key,
            @RequestParam(value = "projectId", required = false) UUID projectId,
            @RequestParam(value = "actor", required = false) String actor) {
        checkProject(projectId);
        settings.reset(key, projectId, actor);
        return settings.effective(projectId);
    }

    /** 某設定的修改紀錄（新到舊）。 */
    @GetMapping("/{key}/history")
    public List<SettingAudit> history(@PathVariable String key) {
        return settings.history(key);
    }

    /** 最近的修改紀錄（全部設定）。 */
    @GetMapping("/history")
    public List<SettingAudit> recent(@RequestParam(value = "limit", defaultValue = "50") int limit) {
        return settings.recent(Math.max(1, Math.min(500, limit)));
    }

    /** 還原某筆修改（把舊值寫回同一範圍）。 */
    @PostMapping("/audit/{auditId}/revert")
    public ResponseEntity<Void> revert(@PathVariable UUID auditId, @RequestBody(required = false) RevertRequest body) {
        settings.revert(auditId, body == null ? null : body.actor());
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(InvalidSettingException.class)
    ResponseEntity<ProblemDetail> invalid(InvalidSettingException e) {
        return ResponseEntity.badRequest().body(ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage()));
    }

    @ExceptionHandler(UnknownSettingException.class)
    ResponseEntity<ProblemDetail> unknown(UnknownSettingException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage()));
    }

    private void checkProject(UUID projectId) {
        if (projectId != null && !projects.exists(projectId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到專案：" + projectId);
        }
    }
}
