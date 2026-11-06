package io.docrefinery.core.embedding;

import java.util.List;

/**
 * 文字向量化模型的抽象介面。
 *
 * <p>實作在 llm 模組（目前為 Voyage）；模型由設定切換，不改呼叫端。
 * 政府場域不得使用陸製模型（例如 bge 系列），地端改用 EmbeddingGemma、TAIDE 嵌入模型。向量化的輸入是 {@code MarkdownRenderer} 產出的正文 MD 切塊；
 * 表格另走結構化入庫，圖表另以視覺模型產生描述後再向量化。
 *
 * <p>實作注意：同一個向量索引只能用同一個模型與維度，換模型要整批重算，因此每筆向量需記錄 {@link #modelId()}。
 */
public interface TextEmbedder {

    /** 模型識別，例如 {@code voyage:voyage-4}。 */
    String modelId();

    /** 向量維度。 */
    int dimensions();

    /**
     * 文件端向量化（建索引時用）。
     *
     * <p>多數雲端向量模型（例如 Voyage）會區分「文件」與「查詢」兩種輸入，混用會降低檢索品質，
     * 因此建索引一律用本方法、查詢一律用 {@link #embedQuery(String)}。
     *
     * @param texts 文字（順序即回傳順序）
     * @return 每段文字的向量，長度皆為 {@link #dimensions()}
     */
    List<float[]> embedDocuments(List<String> texts);

    /**
     * 查詢端向量化（檢索時用）。
     *
     * @param query 查詢文字
     * @return 向量，長度為 {@link #dimensions()}
     */
    float[] embedQuery(String query);
}
