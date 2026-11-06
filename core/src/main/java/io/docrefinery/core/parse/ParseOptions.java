package io.docrefinery.core.parse;

/**
 * 解析選項：引擎無關的共通設定，各 adapter 自行轉成引擎參數。
 *
 * @param firstPage 起始頁（1 起，含），null 表示從第一頁
 * @param lastPage  結束頁（含），null 表示到最後一頁
 * @param ocr       是否對點陣內容做 OCR（掃描檔需要）
 */
public record ParseOptions(Integer firstPage, Integer lastPage, boolean ocr) {

    /** 預設：全部頁面、開啟 OCR。 */
    public static final ParseOptions DEFAULT = new ParseOptions(null, null, true);

    public ParseOptions {
        if (firstPage != null && firstPage < 1) {
            throw new IllegalArgumentException("起始頁從 1 起算：" + firstPage);
        }
        if (firstPage != null && lastPage != null && lastPage < firstPage) {
            throw new IllegalArgumentException("結束頁不可小於起始頁：%d-%d".formatted(firstPage, lastPage));
        }
    }

    /** 只解析指定頁範圍（含頭尾）。 */
    public static ParseOptions pages(int first, int last) {
        return new ParseOptions(first, last, true);
    }

    /** 是否限定了頁範圍。 */
    public boolean hasPageRange() {
        return firstPage != null || lastPage != null;
    }
}
