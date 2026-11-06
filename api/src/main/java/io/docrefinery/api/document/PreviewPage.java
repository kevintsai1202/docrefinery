package io.docrefinery.api.document;

import io.docrefinery.core.doc.ParseIssue;
import io.docrefinery.core.doc.UnifiedDoc;
import io.docrefinery.core.markdown.MarkdownRenderer;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import org.commonmark.Extension;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.html.HtmlRenderer;

/**
 * 預覽頁 HTML：把 MarkdownRenderer 的產出依頁分段轉成 HTML，供人工核對抽取品質。
 *
 * <p>安全：PDF 原文可能含 HTML，commonmark 以 {@code escapeHtml(true)} 跳脫所有原始 HTML、
 * {@code sanitizeUrls(true)} 擋掉 {@code javascript:} 等連結。頁碼標記是 HTML 註解，
 * 因此必須在轉 HTML <b>之前</b>依標記切頁，否則會被跳脫成可見文字。
 */
public final class PreviewPage {

    private static final List<Extension> EXTENSIONS = List.of(TablesExtension.create());
    private static final Parser PARSER = Parser.builder().extensions(EXTENSIONS).build();
    private static final HtmlRenderer HTML = HtmlRenderer.builder()
            .extensions(EXTENSIONS)
            .escapeHtml(true)
            .sanitizeUrls(true)
            .build();

    /** 頁面樣式（內嵌，不依賴外部資源）。 */
    private static final String STYLE = """
            body{font-family:"Microsoft JhengHei","Noto Sans TC",sans-serif;margin:0;background:#f4f5f7;color:#1f2328}
            header{background:#1f2937;color:#fff;padding:16px 24px}
            header h1{margin:0 0 4px;font-size:20px}
            header .meta{font-size:13px;opacity:.85}
            main{max-width:1100px;margin:0 auto;padding:16px}
            section.page{background:#fff;border:1px solid #d0d7de;border-radius:8px;margin:16px 0;padding:8px 24px 16px}
            section.page>h2.page-no{font-size:13px;color:#57606a;border-bottom:1px solid #eaeef2;padding-bottom:6px}
            table{border-collapse:collapse;margin:8px 0;font-size:13px;display:block;overflow-x:auto}
            th,td{border:1px solid #d0d7de;padding:4px 8px;white-space:nowrap}
            th{background:#f6f8fa}
            img{max-width:100%;border:1px solid #eaeef2}
            .issues{background:#fff8c5;border:1px solid #d4a72c;border-radius:6px;padding:6px 12px;font-size:13px}
            """;

    private PreviewPage() {
    }

    /**
     * 產生完整 HTML 頁面。
     *
     * @param doc    UnifiedDoc
     * @param linker 圖片連結（預覽用取圖 API 網址）
     */
    public static String render(UnifiedDoc doc, MarkdownRenderer.ImageLinker linker) {
        String markdown = MarkdownRenderer.render(doc, linker);
        StringBuilder html = new StringBuilder(markdown.length() * 2);
        html.append("<!DOCTYPE html>\n<html lang=\"zh-Hant\"><head><meta charset=\"UTF-8\">")
                .append("<title>").append(escape(doc.sourceName())).append(" — 預覽</title>")
                .append("<style>").append(STYLE).append("</style></head><body>");
        html.append("<header><h1>").append(escape(doc.sourceName())).append("</h1><div class=\"meta\">")
                .append("引擎 ").append(escape(doc.engine().name()))
                .append(doc.engine().version() == null ? "" : " " + escape(doc.engine().version()))
                .append("｜").append(doc.pageCount()).append(" 頁")
                .append("｜結構版本 ").append(escape(doc.schemaVersion()))
                .append("｜SHA-256 ").append(escape(doc.sourceSha256()))
                .append("</div></header><main>");
        appendIssues(html, doc.issues().stream().filter(i -> i.pageNo() == null).toList());

        for (PageChunk chunk : splitPages(markdown)) {
            html.append("<section class=\"page\" id=\"page-").append(chunk.pageNo()).append("\">")
                    .append("<h2 class=\"page-no\">第 ").append(chunk.pageNo()).append(" 頁</h2>");
            appendIssues(html, doc.issues().stream().filter(i -> Objects.equals(i.pageNo(), chunk.pageNo())).toList());
            html.append(HTML.render(PARSER.parse(chunk.markdown())));
            html.append("</section>");
        }
        return html.append("</main></body></html>").toString();
    }

    /** 一頁的 Markdown。 */
    private record PageChunk(int pageNo, String markdown) {
    }

    /** 依頁碼標記切頁（標記本身不放進內容）。 */
    private static List<PageChunk> splitPages(String markdown) {
        List<PageChunk> chunks = new ArrayList<>();
        Matcher m = MarkdownRenderer.PAGE_MARKER.matcher(markdown);
        int pageNo = -1;
        int start = 0;
        while (m.find()) {
            if (pageNo >= 0) {
                chunks.add(new PageChunk(pageNo, markdown.substring(start, m.start())));
            }
            pageNo = Integer.parseInt(m.group(1));
            start = m.end();
        }
        if (pageNo >= 0) {
            chunks.add(new PageChunk(pageNo, markdown.substring(start)));
        }
        return chunks;
    }

    /** 列出解析問題（引擎回報的非致命錯誤）。 */
    private static void appendIssues(StringBuilder html, List<ParseIssue> issues) {
        if (issues.isEmpty()) {
            return;
        }
        html.append("<div class=\"issues\"><strong>解析問題</strong><ul>");
        for (ParseIssue issue : issues) {
            html.append("<li>");
            if (issue.component() != null) {
                html.append('[').append(escape(issue.component())).append("] ");
            }
            html.append(escape(issue.message())).append("</li>");
        }
        html.append("</ul></div>");
    }

    /** HTML 跳脫（標頭、問題訊息等不經 commonmark 的文字）。 */
    private static String escape(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
