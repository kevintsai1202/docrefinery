package io.docrefinery.storage;

import java.util.Arrays;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

/**
 * 批次寫入：一份百頁報告會產生上千個切塊或候選，逐筆 INSERT 的網路往返太多。依固定批量分段送出 batchUpdate。
 */
public final class BatchWriter {

    /** 每批筆數。 */
    public static final int BATCH_SIZE = 500;

    private BatchWriter() {
    }

    /**
     * 分批執行。
     *
     * @return 總筆數
     */
    public static int run(NamedParameterJdbcTemplate named, String sql, MapSqlParameterSource[] rows) {
        for (int from = 0; from < rows.length; from += BATCH_SIZE) {
            named.batchUpdate(sql, Arrays.copyOfRange(rows, from, Math.min(rows.length, from + BATCH_SIZE)));
        }
        return rows.length;
    }
}
