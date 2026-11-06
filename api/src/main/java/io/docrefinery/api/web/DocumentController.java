package io.docrefinery.api.web;

import io.docrefinery.api.intake.DocumentIntakeService;
import io.docrefinery.api.task.TaskTransactions;
import io.docrefinery.api.task.TaskView;
import java.io.IOException;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/**
 * 文件上傳與解析結果。
 */
@RestController
@RequestMapping("/api/v1/documents")
public class DocumentController {

    private final DocumentIntakeService intake;
    private final TaskTransactions tx;

    public DocumentController(DocumentIntakeService intake, TaskTransactions tx) {
        this.intake = intake;
        this.tx = tx;
    }

    /**
     * 上傳文件並建立解析任務。回 202；快取命中時任務狀態直接是 PARSED。
     *
     * @param file multipart 欄位 {@code file}
     */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<TaskView> upload(@RequestParam("file") MultipartFile file) throws IOException {
        if (file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "檔案內容為空");
        }
        TaskView task = intake.submit(file.getOriginalFilename(), file.getContentType(), file.getBytes()).task();
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(task);
    }

    /** 取合併後的 UnifiedDoc JSON（原樣輸出資料庫內容）。 */
    @GetMapping(value = "/{id}/unified", produces = MediaType.APPLICATION_JSON_VALUE)
    public String unified(@PathVariable UUID id) {
        return tx.documentContent(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到解析結果：" + id));
    }
}
