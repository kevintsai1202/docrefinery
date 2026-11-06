package io.docrefinery.llm.audit;

import java.util.regex.Pattern;

/**
 * 內建遮罩規則。目前只有台灣身分證字號一條；之後依 Industry Profile 擴充。
 */
public final class Maskers {

    /** 身分證字號：1 英文字 + 性別碼 1/2 + 8 碼數字，前後不得緊鄰英數字（避免誤遮其他代碼）。 */
    private static final Pattern TW_NATIONAL_ID = Pattern.compile("(?<![A-Za-z0-9])[A-Za-z][12]\\d{8}(?![A-Za-z0-9])");

    private Maskers() {
    }

    /** 遮罩台灣身分證字號為「[身分證字號]」。 */
    public static Masker taiwanNationalId() {
        return text -> text == null ? null : TW_NATIONAL_ID.matcher(text).replaceAll("[身分證字號]");
    }

    /** 不遮罩（測試或明確允許時用）。 */
    public static Masker none() {
        return text -> text;
    }
}
