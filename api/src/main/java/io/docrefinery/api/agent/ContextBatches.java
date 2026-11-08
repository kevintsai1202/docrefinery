package io.docrefinery.api.agent;

import java.util.ArrayList;
import java.util.List;

/**
 * 多文件分批彙整的切批：內容依原順序裝箱，每批 token 不超過上限（單一內容超過上限時自成一批）。
 * 回傳每批的內容索引，引用編號〔n〕由呼叫端依全域索引給，跨批仍一致。
 */
public final class ContextBatches {

    private ContextBatches() {
    }

    /**
     * 切批。
     *
     * @param tokens 各內容的 token 數（依送入順序）
     * @param limit  每批上限
     * @return 每批的內容索引
     */
    public static List<List<Integer>> split(List<Integer> tokens, int limit) {
        List<List<Integer>> out = new ArrayList<>();
        List<Integer> current = new ArrayList<>();
        int sum = 0;
        for (int i = 0; i < tokens.size(); i++) {
            int t = tokens.get(i);
            if (!current.isEmpty() && sum + t > limit) {
                out.add(current);
                current = new ArrayList<>();
                sum = 0;
            }
            current.add(i);
            sum += t;
        }
        if (!current.isEmpty()) {
            out.add(current);
        }
        return out;
    }
}
