package io.docrefinery.storage.s3;

import io.docrefinery.core.storage.ObjectStore;
import io.docrefinery.core.storage.ObjectStoreException;
import java.net.URI;
import java.util.Optional;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;

/**
 * 以 S3 API 實作的物件儲存（AWS SDK v2）。本機接 RustFS；正式環境可接任何 S3 相容服務。
 */
public class S3ObjectStore implements ObjectStore {

    private final S3Client client;
    private final S3Settings settings;

    public S3ObjectStore(S3Client client, S3Settings settings) {
        this.client = client;
        this.settings = settings;
    }

    /**
     * 依設定建立 S3Client 與物件儲存。
     *
     * <p>SDK 2.30 起預設對每個請求附加校驗碼（flexible checksum），部分非 AWS 的 S3 相容服務不支援，
     * 因此設為「必要時才附加／驗證」。
     */
    public static S3ObjectStore create(S3Settings settings) {
        S3ClientBuilder builder = S3Client.builder()
                .region(Region.of(settings.region()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(settings.accessKey(), settings.secretKey())))
                .forcePathStyle(settings.pathStyle())
                .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED);
        if (settings.endpoint() != null && !settings.endpoint().isBlank()) {
            builder.endpointOverride(URI.create(settings.endpoint()));
        }
        return new S3ObjectStore(builder.build(), settings);
    }

    /** 確認 bucket 存在；不存在且設定允許時建立。應用啟動時呼叫一次。 */
    public void ensureBucket() {
        try {
            client.headBucket(b -> b.bucket(settings.bucket()));
        } catch (NoSuchBucketException e) {
            createBucket();
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                createBucket();
            } else {
                throw new ObjectStoreException("檢查 bucket 失敗：" + settings.bucket(), e);
            }
        } catch (SdkException e) {
            throw new ObjectStoreException("檢查 bucket 失敗：" + settings.bucket(), e);
        }
    }

    private void createBucket() {
        if (!settings.createBucketIfMissing()) {
            throw new ObjectStoreException("bucket 不存在且未允許自動建立：" + settings.bucket(), null);
        }
        try {
            client.createBucket(b -> b.bucket(settings.bucket()));
        } catch (SdkException e) {
            throw new ObjectStoreException("建立 bucket 失敗：" + settings.bucket(), e);
        }
    }

    @Override
    public void put(String key, byte[] content, String contentType) {
        try {
            client.putObject(b -> b.bucket(settings.bucket()).key(key).contentType(contentType),
                    RequestBody.fromBytes(content));
        } catch (SdkException e) {
            throw new ObjectStoreException("寫入物件失敗：" + key, e);
        }
    }

    @Override
    public Optional<byte[]> get(String key) {
        try {
            return Optional.of(client.getObjectAsBytes(b -> b.bucket(settings.bucket()).key(key)).asByteArray());
        } catch (NoSuchKeyException e) {
            return Optional.empty();
        } catch (SdkException e) {
            throw new ObjectStoreException("讀取物件失敗：" + key, e);
        }
    }

    @Override
    public boolean exists(String key) {
        try {
            client.headObject(b -> b.bucket(settings.bucket()).key(key));
            return true;
        } catch (NoSuchKeyException e) {
            return false;
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                return false;
            }
            throw new ObjectStoreException("查詢物件失敗：" + key, e);
        } catch (SdkException e) {
            throw new ObjectStoreException("查詢物件失敗：" + key, e);
        }
    }
}
