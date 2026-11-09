package io.docrefinery.api.web;

import io.docrefinery.api.project.DomainService;
import io.docrefinery.api.project.ProjectService;
import java.util.List;
import java.util.NoSuchElementException;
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
import org.springframework.web.bind.annotation.RestController;

/**
 * 領域：建立專案時選擇；設定頁可新增、修改、刪除自訂領域（內建的 profiles/*.yaml 唯讀）。
 */
@RestController
@RequestMapping("/api/v1/domains")
public class DomainController {

    private final DomainService domains;

    public DomainController(DomainService domains) {
        this.domains = domains;
    }

    /** 全部領域（內建在前）。 */
    @GetMapping
    public List<DomainService.DomainView> list() {
        return domains.list();
    }

    @PostMapping
    public ResponseEntity<DomainService.DomainView> create(@RequestBody DomainService.DomainInput body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(domains.create(body));
    }

    @PutMapping("/{id}")
    public DomainService.DomainView update(@PathVariable String id, @RequestBody DomainService.DomainInput body) {
        return domains.update(id, body);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable String id) {
        domains.delete(id);
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(ProjectService.InvalidInputException.class)
    ResponseEntity<ProblemDetail> invalid(RuntimeException e) {
        return problem(HttpStatus.BAD_REQUEST, e);
    }

    @ExceptionHandler({ProjectService.DuplicateNameException.class, DomainService.InUseException.class})
    ResponseEntity<ProblemDetail> conflict(RuntimeException e) {
        return problem(HttpStatus.CONFLICT, e);
    }

    @ExceptionHandler(NoSuchElementException.class)
    ResponseEntity<ProblemDetail> notFound(RuntimeException e) {
        return problem(HttpStatus.NOT_FOUND, e);
    }

    private static ResponseEntity<ProblemDetail> problem(HttpStatus s, RuntimeException e) {
        return ResponseEntity.status(s).body(ProblemDetail.forStatusAndDetail(s, e.getMessage()));
    }
}
