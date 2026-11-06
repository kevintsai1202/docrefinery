package io.docrefinery.core.doc;

import java.time.Instant;
import java.util.List;

/**
 * 統一中繼資料（IR）：不論用哪個解析引擎，解析結果都轉成這個結構，下游清洗與入庫只認它。
 *
 * <p>結構：Document → Page → Block（TextBlock / TableBlock / ImageBlock）。
 * 文件層級的 {@link #textBlocks()}、{@link #tables()}、{@link #images()} 對應需求討論中的
 * text_blocks、raw_tables、cropped_images。
 *
 * @param schemaVersion 本結構的版本，結構變更時遞增（1.1 加 issues、1.2 加 ImageBlock.innerTexts），供舊快取判斷是否要重解析
 * @param sourceName    原始檔名
 * @param sourceSha256  原始檔內容雜湊，解析快取去重與溯源用
 * @param engine        產生此文件的解析引擎
 * @param parsedAt      解析完成時間
 * @param pages         各頁內容，依頁碼排序
 * @param issues        引擎回報的非致命問題（1.1 版新增）；沒有問題時為空清單，舊版 JSON 讀回時也是空清單
 */
public record UnifiedDoc(
        String schemaVersion,
        String sourceName,
        String sourceSha256,
        EngineInfo engine,
        Instant parsedAt,
        List<Page> pages,
        List<ParseIssue> issues) {

    /** 目前的結構版本。 */
    public static final String CURRENT_SCHEMA_VERSION = "1.2";

    public UnifiedDoc {
        pages = pages == null ? List.of() : List.copyOf(pages);
        issues = issues == null ? List.of() : List.copyOf(issues);
    }

    /** 建立沒有問題紀錄的文件（多數 mapper 使用；問題由 adapter 依引擎狀態另行附加）。 */
    public UnifiedDoc(String schemaVersion, String sourceName, String sourceSha256, EngineInfo engine,
                      Instant parsedAt, List<Page> pages) {
        this(schemaVersion, sourceName, sourceSha256, engine, parsedAt, pages, List.of());
    }

    /** 回傳附上指定問題紀錄的新文件（record 不可變）。 */
    public UnifiedDoc withIssues(List<ParseIssue> newIssues) {
        return new UnifiedDoc(schemaVersion, sourceName, sourceSha256, engine, parsedAt, pages, newIssues);
    }

    /** 頁數。 */
    public int pageCount() {
        return pages.size();
    }

    /** 全文件的文字區塊，依頁碼與閱讀順序。 */
    public List<TextBlock> textBlocks() {
        return blocksOf(TextBlock.class);
    }

    /** 全文件的原始表格。 */
    public List<TableBlock> tables() {
        return blocksOf(TableBlock.class);
    }

    /** 全文件的裁切圖片。 */
    public List<ImageBlock> images() {
        return blocksOf(ImageBlock.class);
    }

    /** 依型別收集所有頁面的區塊。 */
    private <T extends Block> List<T> blocksOf(Class<T> type) {
        return pages.stream()
                .flatMap(p -> p.blocks().stream())
                .filter(type::isInstance)
                .map(type::cast)
                .toList();
    }
}
