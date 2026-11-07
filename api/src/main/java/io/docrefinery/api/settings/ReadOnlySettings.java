package io.docrefinery.api.settings;

import io.docrefinery.api.config.AiProperties;
import io.docrefinery.api.config.DocrefineryProperties;
import java.util.ArrayList;
import java.util.List;
import org.springframework.core.env.Environment;

/**
 * 設定頁的唯讀資訊：啟動才讀的基礎設定與金鑰狀態。
 * 採明確白名單逐項列出，不以反射傾印設定物件（避免密碼外流）。密碼一律不顯示；金鑰只顯示前後各 4 碼。
 */
public class ReadOnlySettings {

    /**
     * 一項唯讀設定。
     *
     * @param group 分組
     * @param label 名稱
     * @param value 顯示值（金鑰已遮罩）
     * @param note  如何修改
     */
    public record Item(String group, String label, String value, String note) {
    }

    private static final String ENV_NOTE = "改 .env 或 application.yml 後重啟";

    private ReadOnlySettings() {
    }

    /** 唯讀清單。 */
    public static List<Item> items(DocrefineryProperties p, AiProperties ai, Environment env) {
        List<Item> out = new ArrayList<>();
        out.add(new Item("金鑰", "LLM（API_KEY）", mask(ai.llm().apiKey()), "改 .env 後重啟"));
        out.add(new Item("金鑰", "Jev（TYPESAFE_API_KEY）", mask(ai.jev().apiKey()), "改 .env 後重啟"));
        out.add(new Item("金鑰", "Voyage（VOYAGE_API_KEY）", mask(ai.voyage().apiKey()), "改 .env 後重啟"));
        out.add(new Item("模型", "LLM 模型", ai.llm().model(), ENV_NOTE));
        out.add(new Item("模型", "LLM 端點", ai.llm().baseUrl(), ENV_NOTE));
        out.add(new Item("模型", "Jev 模型", ai.jev().model(), ENV_NOTE));
        out.add(new Item("模型", "向量模型", ai.voyage().model() + "（" + ai.voyage().dimensions() + " 維，與資料表 vector(1024) 綁定，改了要重建全部索引）", ENV_NOTE));
        out.add(new Item("連線", "資料庫", stripCredentials(env.getProperty("spring.datasource.url", "")), ENV_NOTE));
        out.add(new Item("連線", "物件儲存", p.s3().endpoint() + "（bucket " + p.s3().bucket() + "）", ENV_NOTE));
        out.add(new Item("連線", "docling-serve", p.docling().baseUrl(), ENV_NOTE));
        out.add(new Item("背景處理", "輪詢間隔", p.worker().pollInterval().toString(), ENV_NOTE));
        out.add(new Item("背景處理", "解析分批頁數", Integer.toString(p.worker().batchSize()), ENV_NOTE));
        out.add(new Item("背景處理", "租約（解析／索引／歸類／摘要）", p.worker().lease() + "／" + p.worker().indexLease() + "／"
                + p.worker().classifyLease() + "／" + p.worker().summaryLease(), ENV_NOTE));
        out.add(new Item("系統", "服務埠", env.getProperty("server.port", "8080"), ENV_NOTE));
        out.add(new Item("系統", "租戶", p.tenant(), ENV_NOTE));
        return out;
    }

    /**
     * 金鑰遮罩：只顯示前後各 4 碼，中間以 • 取代；12 碼以下只顯示最後 2 碼；空白顯示「未設定」。
     */
    static String mask(String key) {
        if (key == null || key.isBlank()) {
            return "未設定";
        }
        String k = key.strip();
        if (k.length() <= 12) {
            return "•".repeat(Math.max(4, k.length() - 2)) + k.substring(k.length() - 2);
        }
        return k.substring(0, 4) + "•".repeat(8) + k.substring(k.length() - 4);
    }

    /** JDBC URL 去掉可能內嵌的帳密參數。 */
    static String stripCredentials(String url) {
        return url.replaceAll("(?i)(user|password)=[^&;]*", "$1=•••");
    }
}
