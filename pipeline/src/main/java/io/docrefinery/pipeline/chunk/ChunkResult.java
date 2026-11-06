package io.docrefinery.pipeline.chunk;

import java.util.List;

/**
 * 切塊結果。
 *
 * @param chunks  切塊，依閱讀順序
 * @param skipped 刻意略過的 Block
 */
public record ChunkResult(List<Chunk> chunks, List<SkippedBlock> skipped) {

    public ChunkResult {
        chunks = List.copyOf(chunks);
        skipped = List.copyOf(skipped);
    }
}
