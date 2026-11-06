package io.docrefinery.api.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.http.ProblemDetail;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

/**
 * 超過整體上傳上限的訊息（實際觸發要靠 Tomcat，見類別說明；這裡只驗訊息內容）。
 */
class UploadExceptionHandlerTest {

    @Test
    void returns413WithLimitInChinese() {
        ProblemDetail problem = new UploadExceptionHandler("200MB")
                .tooLarge(new MaxUploadSizeExceededException(200L * 1024 * 1024));

        assertThat(problem.getStatus()).isEqualTo(413);
        assertThat(problem.getDetail()).contains("200MB", "上限");
    }
}
