package io.docrefinery.core.doc;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * UnifiedDoc 的工具方法。
 */
public final class UnifiedDocs {

    private UnifiedDocs() {
    }

    /**
     * 合併同一份原始檔分批解析的結果：頁面依頁碼排序串接，issues 依批次順序串接。
     *
     * <p>注意：引擎的 Block id（例如 Docling 的 {@code #/texts/3}）在每批各自編號，合併後只有
     * 「頁碼 + id」才唯一。
     *
     * @param parts 各批結果，順序不拘
     * @return 合併後的文件；引擎資訊取第一批，parsedAt 為合併當下
     * @throws IllegalArgumentException 沒有任何批次、批次來自不同原始檔，或頁碼重疊
     */
    public static UnifiedDoc merge(List<UnifiedDoc> parts) {
        if (parts == null || parts.isEmpty()) {
            throw new IllegalArgumentException("沒有可合併的批次");
        }
        UnifiedDoc first = parts.getFirst();
        List<Page> pages = new ArrayList<>();
        List<ParseIssue> issues = new ArrayList<>();
        /** 已出現的頁碼，用來偵測批次重疊。 */
        Set<Integer> seen = new HashSet<>();
        for (UnifiedDoc part : parts) {
            if (!first.sourceSha256().equals(part.sourceSha256())) {
                throw new IllegalArgumentException("批次來自不同原始檔：%s 與 %s"
                        .formatted(first.sourceSha256(), part.sourceSha256()));
            }
            for (Page page : part.pages()) {
                if (!seen.add(page.pageNo())) {
                    throw new IllegalArgumentException("批次頁碼重疊：第 " + page.pageNo() + " 頁");
                }
                pages.add(page);
            }
            issues.addAll(part.issues());
        }
        pages.sort(Comparator.comparingInt(Page::pageNo));
        return new UnifiedDoc(UnifiedDoc.CURRENT_SCHEMA_VERSION, first.sourceName(), first.sourceSha256(),
                first.engine(), Instant.now(), pages, issues);
    }
}
