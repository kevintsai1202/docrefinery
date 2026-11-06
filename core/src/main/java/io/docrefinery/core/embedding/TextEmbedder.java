package io.docrefinery.core.embedding;

import java.util.List;

/**
 * 文字向量化模型的抽象介面（目前只定義介面，尚無實作）。
 *
 * <p>規劃：llm 模組把 Spring AI 的 {@code EmbeddingModel} 轉接成本介面，模型（本地 Ollama bge-m3、
 * OpenAI、Gemini 等）由設定切換，不改呼叫端。向量化的輸入是 {@code MarkdownRenderer} 產出的正文 MD 切塊；
 * 表格另走結構化入庫，圖表另以視覺模型產生描述後再向量化。
 *
 * <p>實作注意：同一個向量索引只能用同一個模型與維度，換模型要整批重算，因此每筆向量需記錄 {@link #modelId()}。
 */
public interface TextEmbedder {

    /** 模型識別，例如 {@code ollama:bge-m3}、{@code openai:text-embedding-3-large}。 */
    String modelId();

    /** 向量維度。 */
    int dimensions();

    /**
     * 批次向量化。
     *
     * @param texts 文字（順序即回傳順序）
     * @return 每段文字的向量，長度皆為 {@link #dimensions()}
     */
    List<float[]> embed(List<String> texts);
}
