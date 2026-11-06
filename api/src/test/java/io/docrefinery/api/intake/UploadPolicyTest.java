package io.docrefinery.api.intake;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;

/**
 * 上傳檢查：依檔案內容判斷格式（不信任副檔名與用戶端 Content-Type）、副檔名需與內容一致、依格式限制大小。
 */
class UploadPolicyTest {

    private final UploadPolicy policy = new UploadPolicy(
            DataSize.ofMegabytes(1), DataSize.ofKilobytes(2), DataSize.ofKilobytes(1));

    @Test
    void acceptsPdf() throws IOException {
        UploadPolicy.Accepted ok = policy.check("報告.pdf", pdf());

        assertThat(ok.kind()).isEqualTo(UploadPolicy.Kind.PDF);
        assertThat(ok.contentType()).isEqualTo("application/pdf");
    }

    @Test
    void acceptsOfficeOpenXmlByZipEntries() throws IOException {
        assertThat(policy.check("a.docx", ooxml("word/document.xml")).kind()).isEqualTo(UploadPolicy.Kind.DOCX);
        assertThat(policy.check("a.pptx", ooxml("ppt/presentation.xml")).kind()).isEqualTo(UploadPolicy.Kind.PPTX);
        assertThat(policy.check("a.XLSX", ooxml("xl/workbook.xml")).contentType())
                .isEqualTo("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    }

    @Test
    void acceptsImagesByMagicBytes() {
        assertThat(policy.check("a.png", bytes(0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A)).contentType())
                .isEqualTo("image/png");
        assertThat(policy.check("a.jpeg", bytes(0xFF, 0xD8, 0xFF, 0xE0)).contentType()).isEqualTo("image/jpeg");
        assertThat(policy.check("a.tif", bytes('I', 'I', 0x2A, 0x00)).contentType()).isEqualTo("image/tiff");
    }

    /** 舊版 Office（OLE2）不收，請使用者另存新版格式。 */
    @Test
    void rejectsLegacyOfficeWithHint() {
        assertThatThrownBy(() -> policy.check("a.doc", bytes(0xD0, 0xCF, 0x11, 0xE0, 0xA1, 0xB1, 0x1A, 0xE1)))
                .isInstanceOf(UploadPolicy.UnsupportedUploadException.class)
                .hasMessageContaining(".docx");
    }

    @Test
    void rejectsUnknownContent() {
        assertThatThrownBy(() -> policy.check("a.pdf", "MZ 執行檔".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(UploadPolicy.UnsupportedUploadException.class);
        // 一般 zip（不是 Office）也不收
        assertThatThrownBy(() -> policy.check("a.docx", zipWith("readme.txt")))
                .isInstanceOf(UploadPolicy.UnsupportedUploadException.class);
    }

    /** 解析引擎依副檔名選處理方式：副檔名與內容不符一律拒絕，不默默改名。 */
    @Test
    void rejectsExtensionMismatch() throws IOException {
        assertThatThrownBy(() -> policy.check("report.pdf", ooxml("word/document.xml")))
                .isInstanceOf(UploadPolicy.UnsupportedUploadException.class)
                .hasMessageContaining("副檔名");
        assertThatThrownBy(() -> policy.check("report", pdf()))
                .isInstanceOf(UploadPolicy.UnsupportedUploadException.class);
    }

    /** 依格式各自的大小上限。 */
    @Test
    void enforcesPerKindSizeLimits() throws IOException {
        byte[] bigDocx = ooxml("word/document.xml", 3000);
        assertThatThrownBy(() -> policy.check("a.docx", bigDocx))
                .isInstanceOf(UploadPolicy.UploadTooLargeException.class)
                .hasMessageContaining("2KB");
        byte[] bigPng = new byte[1500];
        System.arraycopy(bytes(0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A), 0, bigPng, 0, 8);
        assertThatThrownBy(() -> policy.check("a.png", bigPng)).isInstanceOf(UploadPolicy.UploadTooLargeException.class);
        // PDF 上限 1MB，小檔通過
        assertThat(policy.check("a.pdf", pdf()).kind()).isEqualTo(UploadPolicy.Kind.PDF);
    }

    private static byte[] pdf() throws IOException {
        try (PDDocument d = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            d.addPage(new PDPage());
            d.save(out);
            return out.toByteArray();
        }
    }

    /** 產生含 [Content_Types].xml 與指定主檔的 OOXML 壓縮檔。 */
    private static byte[] ooxml(String mainPart) throws IOException {
        return ooxml(mainPart, 10);
    }

    private static byte[] ooxml(String mainPart, int payloadBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.setLevel(0);
            zip.putNextEntry(new ZipEntry("[Content_Types].xml"));
            zip.write("<Types/>".getBytes(StandardCharsets.UTF_8));
            zip.putNextEntry(new ZipEntry(mainPart));
            zip.write(new byte[payloadBytes]);
        }
        return out.toByteArray();
    }

    private static byte[] zipWith(String entry) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(out)) {
                zip.putNextEntry(new ZipEntry(entry));
                zip.write(1);
            }
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] bytes(int... values) {
        byte[] b = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            b[i] = (byte) values[i];
        }
        return b;
    }
}
