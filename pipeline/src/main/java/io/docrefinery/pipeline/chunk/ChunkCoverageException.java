package io.docrefinery.pipeline.chunk;

/**
 * 有 Block 既不在任何切塊、也不在略過清單：切塊器漏掉內容，該文件不得入庫。
 */
public class ChunkCoverageException extends RuntimeException {

    public ChunkCoverageException(String message) {
        super(message);
    }
}
