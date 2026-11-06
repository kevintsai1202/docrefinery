package io.docrefinery.api.web;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

/**
 * 上傳超過整體硬上限（spring.servlet.multipart.max-file-size）時，回中文說明的 413。
 *
 * <p>這個例外在 Tomcat 解析 multipart 時就丟出，還沒進到 controller，因此 MockMvc 測不到，需以實際啟動的應用驗證。
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class UploadExceptionHandler {

    /** 整體上限（顯示在訊息中）。 */
    private final String maxFileSize;

    public UploadExceptionHandler(@Value("${spring.servlet.multipart.max-file-size:1MB}") String maxFileSize) {
        this.maxFileSize = maxFileSize;
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ProblemDetail tooLarge(MaxUploadSizeExceededException e) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONTENT_TOO_LARGE,
                "檔案超過上傳上限 " + maxFileSize + "（各格式另有上限：PDF 較大，Office 與圖片較小）");
        problem.setTitle("檔案過大");
        return problem;
    }
}
