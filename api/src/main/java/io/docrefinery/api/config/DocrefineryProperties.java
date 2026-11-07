package io.docrefinery.api.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

/**
 * Docrefinery 設定（application.yml 的 {@code docrefinery.*}，可用環境變數覆寫）。
 *
 * @param tenant  M2a 尚無認證，所有資料歸到此租戶
 * @param docling docling-serve 連線
 * @param s3      物件儲存連線
 * @param worker  背景解析 worker
 * @param upload  上傳檢查
 * @param ocr      OCR 後處理
 * @param profiles 領域設定（Industry Profile YAML）
 * @param classify 切塊議題歸類
 * @param search   多層檢索
 * @param summary  報告×議題摘要
 */
@ConfigurationProperties("docrefinery")
public record DocrefineryProperties(
        @DefaultValue("default") String tenant,
        @DefaultValue Docling docling,
        @DefaultValue S3 s3,
        @DefaultValue Worker worker,
        @DefaultValue Upload upload,
        @DefaultValue Ocr ocr,
        @DefaultValue Profiles profiles,
        @DefaultValue Classify classify,
        @DefaultValue Search search,
        @DefaultValue Summary summary) {

    /**
     * 報告×議題摘要。
     *
     * @param maxInputChars         單次摘要輸入字數上限；超過就分組摘要再合成
     * @param maxPoints             每個議題最多幾個重點
     * @param maxSourceCharsSupport 支持檢查時每個重點送 Jev 的來源字數上限（大表格過短會誤判為不支持）
     * @param supportThreshold      Jev 支持機率低於此值的重點標記待審
     * @param includePendingReview  待審切塊是否納入摘要（預設否）
     */
    public record Summary(
            @DefaultValue("6000") int maxInputChars,
            @DefaultValue("8") int maxPoints,
            @DefaultValue("3000") int maxSourceCharsSupport,
            @DefaultValue("0.5") double supportThreshold,
            @DefaultValue("false") boolean includePendingReview) {
    }

    /**
     * 多層檢索（專案＋議題 → 專案 → 全庫）。
     *
     * @param candidates       每層每軌（向量、關鍵字）撈的候選數
     * @param minHits          累計至少幾筆才不再擴大範圍
     * @param minScore         累計結果中最高向量相似度至少多少才不再擴大（只看向量軌道）
     * @param rerank           是否以 Jev 重排（需 Jev 金鑰）
     * @param rerankCandidates 送重排的筆數上限（每筆一次 Jev 呼叫）
     */
    public record Search(
            @DefaultValue("50") int candidates,
            @DefaultValue("3") int minHits,
            @DefaultValue("0.35") double minScore,
            @DefaultValue("true") boolean rerank,
            @DefaultValue("20") int rerankCandidates) {
    }

    /**
     * 切塊議題歸類（Jev）。
     *
     * @param reviewThreshold Jev 信心低於此值的切塊標為待審（分布集中度，需依實際資料調整）
     * @param maxContentChars 送給 Jev 的切塊內容上限（大表格會截斷，避免不可重試的 400）
     */
    public record Classify(@DefaultValue("0.6") double reviewThreshold, @DefaultValue("2000") int maxContentChars) {
    }

    /**
     * 領域設定目錄。
     *
     * @param dir 存放 *.yaml 的目錄；空白時依序找 ./profiles、../profiles（從專案根目錄或 api/ 啟動都找得到）
     */
    public record Profiles(@DefaultValue("") String dir) {
    }

    /**
     * OCR 後處理。
     *
     * @param toTraditional 掃描頁（無文字層）與圖片的 OCR 文字簡轉繁（台灣用字）。
     *                      docling 預設的 RapidOCR 以簡中為主，會輸出簡體字；有文字層的頁面不受影響
     */
    public record Ocr(@DefaultValue("true") boolean toTraditional) {
    }

    /**
     * 上傳大小上限（依格式）。{@code spring.servlet.multipart.max-file-size} 是整體硬上限，須不小於這裡最大值。
     *
     * @param maxPdfSize    PDF：分批解析，可較大
     * @param maxOfficeSize DOCX／PPTX／XLSX：整份一次解析，過大會超過引擎處理時限
     * @param maxImageSize  圖片
     */
    public record Upload(
            @DefaultValue("200MB") DataSize maxPdfSize,
            @DefaultValue("50MB") DataSize maxOfficeSize,
            @DefaultValue("20MB") DataSize maxImageSize) {
    }

    /**
     * docling-serve 連線設定。
     *
     * @param baseUrl         服務位址
     * @param connectTimeout  連線逾時
     * @param readTimeout     單次轉換的讀取逾時；須大於 docling-serve 的 DOCLING_SERVE_MAX_SYNC_WAIT
     * @param tableMode       表格模式 accurate／fast
     * @param documentTimeout 傳給 docling-serve 的單次轉換上限
     */
    public record Docling(
            @DefaultValue("http://localhost:5001") String baseUrl,
            @DefaultValue("10s") Duration connectTimeout,
            @DefaultValue("15m") Duration readTimeout,
            @DefaultValue("accurate") String tableMode,
            @DefaultValue("10m") Duration documentTimeout) {
    }

    /**
     * S3 相容物件儲存設定（本機 RustFS）。
     *
     * @param endpoint              服務位址；AWS S3 留空
     * @param region                區域
     * @param accessKey             存取金鑰
     * @param secretKey             秘密金鑰
     * @param bucket                bucket
     * @param pathStyle             路徑式定址（RustFS 需要）
     * @param createBucketIfMissing 啟動時自動建立 bucket
     */
    public record S3(
            @DefaultValue("http://localhost:9000") String endpoint,
            @DefaultValue("us-east-1") String region,
            @DefaultValue("docrefinery") String accessKey,
            @DefaultValue("docrefinery-dev-secret") String secretKey,
            @DefaultValue("docrefinery") String bucket,
            @DefaultValue("true") boolean pathStyle,
            @DefaultValue("true") boolean createBucketIfMissing) {
    }

    /**
     * 背景解析 worker 設定。
     *
     * <p>批次大小的取捨：CPU 版 docling-serve 實測每頁 25～74 秒，5 頁最壞約 370 秒，
     * 低於 docling-serve 同步等待上限 600 秒並留有餘裕；10 頁最壞 740 秒會逾時。
     * 租約須大於單批最壞耗時（≈ docling 讀取逾時 15 分鐘），否則解析中的任務會被其他 worker 搶走。
     *
     * @param enabled      是否啟用排程（測試時關閉，改手動呼叫）
     * @param pollInterval 無任務時的輪詢間隔
     * @param batchSize    每批送給引擎的頁數
     * @param maxAttempts  每個任務最多嘗試次數
     * @param lease        解析租約；每完成一批續租
     * @param indexLease   建索引租約（切塊＋向量化一份文件）；須大於大型文件的最壞耗時
     * @param classifyLease 議題歸類租約（一份文件所有切塊的 Jev 呼叫）
     * @param summaryLease 摘要租約（一份文件所有議題的 LLM 與 Jev 呼叫）
     */
    public record Worker(
            @DefaultValue("true") boolean enabled,
            @DefaultValue("5s") Duration pollInterval,
            @DefaultValue("5") int batchSize,
            @DefaultValue("3") int maxAttempts,
            @DefaultValue("20m") Duration lease,
            @DefaultValue("15m") Duration indexLease,
            @DefaultValue("15m") Duration classifyLease,
            @DefaultValue("30m") Duration summaryLease) {
    }
}
