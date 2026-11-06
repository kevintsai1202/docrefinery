package io.docrefinery.api.web;

import io.docrefinery.api.task.TaskTransactions;
import io.docrefinery.api.task.TaskView;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * 解析任務查詢。
 */
@RestController
@RequestMapping("/api/v1/tasks")
public class TaskController {

    private final TaskTransactions tx;

    public TaskController(TaskTransactions tx) {
        this.tx = tx;
    }

    /** 任務狀態與進度。 */
    @GetMapping("/{id}")
    public TaskView get(@PathVariable UUID id) {
        return tx.find(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到任務：" + id));
    }
}
