package io.docrefinery.storage.s3;

/**
 * S3 相容物件儲存的連線設定。換服務（RustFS、AWS S3、Cloudflare R2、SeaweedFS…）只改這組設定。
 *
 * @param endpoint              服務位址，例如 {@code http://localhost:9000}；AWS S3 可為 null（使用預設端點）
 * @param region                區域；RustFS 隨意填（例如 us-east-1），R2 用 {@code auto}
 * @param accessKey             存取金鑰
 * @param secretKey             秘密金鑰
 * @param bucket                bucket 名稱
 * @param pathStyle             是否用路徑式定址（RustFS、SeaweedFS 需要 true）
 * @param createBucketIfMissing 啟動時 bucket 不存在就建立；權限受限的金鑰（例如只限單一 bucket）要設 false
 */
public record S3Settings(
        String endpoint,
        String region,
        String accessKey,
        String secretKey,
        String bucket,
        boolean pathStyle,
        boolean createBucketIfMissing) {
}
