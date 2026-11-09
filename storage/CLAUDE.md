# docrefinery-storage — 模組指引

跨模組規則見 [../CLAUDE.md](../CLAUDE.md)；資料結構見 [../core/CLAUDE.md](../core/CLAUDE.md)。

## 責任與邊界

**放這裡**
- PostgreSQL 存取：JPA Entity、Spring Data Repository、Flyway migration（`src/main/resources/db/migration`）。
- 物件儲存實作：`S3ObjectStore`（實作 core 的 `ObjectStore`，AWS SDK v2）。

**不放這裡**
- 業務流程（任務排程、解析、上傳受理）：屬 api。
- Spring Bean 組裝：storage 不宣告 `@Configuration`；`S3ObjectStore` 由 api 以 `S3ObjectStore.create(settings)` 建立。Repository 由應用的自動設定掃描（應用類別放在根套件 `io.docrefinery`）。

## 相依

- 專案內：core。
- 外部：spring-boot-starter-data-jpa、spring-boot-starter-flyway、flyway-database-postgresql、postgresql（runtime）、`software.amazon.awssdk:s3`。

## 建置與測試（PowerShell 7，於專案根目錄）

```powershell
# 需要 Docker（Testcontainers 起 PostgreSQL 與 RustFS）；*IT 只在 verify 執行
mvn -pl storage -am clean verify 2>&1 | Tee-Object -FilePath logs/mvn-storage-verify.log
```

## 資料表（V1～V14）

| 表 | 用途 |
| --- | --- |
| `parse_task`（V1） | 解析任務：狀態、嘗試次數、分批進度（`total_pages`／`pages_done`）、租約（`lease_expires_at`）、`@Version` |
| `parse_task_batch`（V1） | 分批結果（jsonb）；重試時從最後一批續跑，合併成功後刪除。唯一鍵 (task_id, batch_no) 防重複寫入 |
| `parsed_document`（V1、V2、V4） | 合併後的 UnifiedDoc（jsonb），同時是解析快取：唯一鍵 (tenant_id, source_sha256, engine, schema_version)。V2 加 `issues` 產生欄位；V4 加索引狀態 `index_status` |
| `ai_call_log`（V3） | 對外 AI 呼叫稽核（LLM、Jev、Voyage）：供應商、模型、用途、token、狀態；預設只存遮罩後輸入的 SHA-256 與長度 |
| `document_chunk`（V4） | 切塊與向量：`embedding vector(1024)`（HNSW cosine）、`content` 的 trigram GIN 索引、`block_ids`／`heading_path`（jsonb）溯源。以 `DocumentChunkStore`（JdbcClient）存取，不是 JPA 實體 |
| `project`（V5） | 專案（知識庫）：名稱、領域代號。預設專案固定 id `00000000-0000-0000-0000-000000000001` |
| `document`（V5、V7、V9、V11、V13） | 每次上傳一筆，id 對外使用；`task_id` → `parse_task.document_id` 對到共用的解析結果。另含歸類（`classify_status`）、摘要（`summary_status`）、表格入庫（`table_status`）、維度對齊（`align_status`）四個階段的狀態與租約 |
| `project_topic`（V6） | 專案議題清單（名稱唯一、來源 AI／USER、順序）；整批取代 |
| `chunk_topic`（V7、V8） | 切塊議題歸類（文件 × 切塊）：議題或「其他」、confidence、各議題機率（jsonb）、是否待審。`chunk_id` 以 ON DELETE CASCADE 參照 `document_chunk`。以 `ChunkTopicStore`（JdbcClient）存取。V8 加 `ai_topic`（Jev 原判）、`reviewed_by`、`reviewed_at`（人工改判） |
| `topic_summary`（V9） | 報告×議題摘要：重點陣列（jsonb，含來源切塊與支持機率）、用到的切塊、輸入指紋、因待審未納入數。唯一鍵 (document_id, topic)。以 `TopicSummaryStore`（JdbcClient）存取 |
| `chunk_digest`（V16） | 章節摘要與文件摘要（RAG 父層）：掛在 parsed_document（專案間共用），`chunk_ids` jsonb 記涵蓋的切塊（切塊→章節用 `@>`，不用 `?`）、估計 token、向量。狀態在 `parsed_document.digest_status`；`replaceChunks` 會刪摘要並重設為 PENDING。以 `ChunkDigestStore` 存取 |
| `setting_value`、`setting_audit`（V10） | 執行期設定（只存改過的值，`UNIQUE NULLS NOT DISTINCT` 讓全域值同鍵唯一）與每次修改的稽核（舊值 → 新值，重設為 NULL）。以 `SettingStore` 存取 |
| `doc_table`、`table_fact`（V11、V13、V14） | 統計表（一表一筆，含溯源、形狀類型、專案表格種類 `category_code`、驗證與對齊問題）與事實（一格一筆，含列／欄標籤路徑、期間、原值與單位、維度 `dimensions` JSONB、標準值 `std_value`／`std_unit`、是否彙總格 `is_total`、指標名稱 `indicator`）。以 `TableFactStore`、`FactQueryStore` 存取 |
| `project_table_category`、`project_dimension`、`project_dimension_value`、`project_schema_audit`（V12） | 專案的表格種類、維度與標準值對照表（含同義詞、行政區上層值、縣市改制生效期間與 `replaced_by`）及定義修改紀錄。以 `ProjectSchemaStore` 存取 |
| `alignment_candidate`（V13） | 對不到維度值的標籤（專案層級彙總：正規化鍵、原始寫法樣本、所在分組、出現次數、狀態 PENDING／ACCEPTED／IGNORED） |

V9 也在 `document` 加了摘要狀態：`summary_status`（PENDING → SUMMARIZING → SUMMARIZED／FAILED）、`summary_started_at`、`summary_error`。以下時機摘要會重新排入：歸類完成、人工改判、議題變更、重建索引。其中議題變更與重建索引另外會刪除既有摘要。這些重設都在 storage 的寫入端、同一個交易內完成，不會被繞過。

V7 也在 `document` 加了歸類狀態：`classify_status`（PENDING → CLASSIFYING → CLASSIFIED／FAILED）、`classify_started_at`（租約）、`classify_error`。領取時只鎖 document（`FOR UPDATE OF d SKIP LOCKED`），避免與建索引 worker 搶 parsed_document；只領「專案有議題、解析結果已 INDEXED」的文件。

V4 也在 `parsed_document` 加了索引狀態：`index_status`（PENDING → INDEXING → INDEXED／FAILED，預設 PENDING）、`index_error`、`index_started_at`（租約）、`indexed_at`。V4 需要 `vector`、`pg_trgm` 擴充套件（pgvector 映像內建，建立需 superuser）。

所有表都有 `tenant_id`（M2a 固定 `default`）。

- V23 `audit_finding`、`audit_run`（稽核，`audit/AuditStore`）：以「文件＋區塊＋種類＋方向＋列＋欄」upsert，保留人工覆核（CONFIRMED／DISMISSED）；detail 改變時清掉原因，自動排除的改回 OPEN；沒再出現的刪除。
- V25 `audit_finding` 加 `llm_verdict`／`llm_reason`／`llm_suggest`（JSONB）／`llm_checked_at`：LLM 看原表確認結果；`AuditStore.toVerify`／`verify`（只在 OPEN 時改狀態）／`adopt`（建議值寫回 `table_fact.value`，issue 記原值）。

- V24 `chunk_projection`、`vector_space_build`（向量空間，`vector/VectorSpaceStore`）：專案切塊的 3D 座標；切塊經 document → parse_task → document_chunk 找到；k 近鄰用原始向量 `<=>`。

## 慣例與已知陷阱

- **結構變更只加新的 Flyway 版本檔**（V2、V3…），不改已套用的版本。V1 在 2026-11-06 首次套用到本機 compose 資料庫。
- `ddl-auto=validate`：Hibernate 只驗證、不改表。
- **只要中繼資料時不要用 `findById` 載入 `ParsedDocumentEntity`**：實體會連同可能數 MB 的 `content` 一起讀出。用 `findHeaderById`／`findHeaderByCacheKey`（回傳 `DocumentHeader`，不含 content）；只有真的需要正文（產生 Markdown）才載入實體。
- 從 jsonb 取局部資料：查詢時用 `content->'x'` 仍要讀出並解壓整份 jsonb，只省網路與 Java 解析；常用的小欄位改成產生欄位（如 `issues`），讀取時完全不碰 content。
- **雜湊欄位用 `VARCHAR(64)`，不要用 `CHAR(n)`**：PostgreSQL 回報為 `bpchar`，Hibernate validate 會判定型別不符而啟動失敗。
- jsonb 欄位以 `String` + `@JdbcTypeCode(SqlTypes.JSON)` + `columnDefinition = "jsonb"` 映射，存入的是真正的 JSON（IT 以 `content->>'key'` 驗證過，不會被包成字串）。
- 狀態變更只透過 `ParseTaskEntity` 的方法（`startParsing`、`batchCompleted`、`completed`、`failedAttempt`），內部用 `TaskStatus.requireTransitionTo` 檢查。
- `lockNextClaimable` 用 `FOR UPDATE SKIP LOCKED`，**必須在交易內呼叫**；多 worker 並行不會撿到同一筆（IT 已驗證）。
- 不要把實體帶出交易、跨外部 HTTP 呼叫後再存回（`@Version` 衝突）；每次更新在短交易內依 id 重讀。
- S3：`S3ObjectStore.create` 已設 path-style 與 checksum `WHEN_REQUIRED`（非 AWS 的 S3 相容服務需要）。不使用 MinIO。
- Testcontainers 2.x：`org.testcontainers.postgresql.PostgreSQLContainer`（artifact `testcontainers-postgresql`）；RustFS 用 `GenericContainer` 等 `/health`。測試映像沿用 compose 的 `pgvector/pgvector:0.8.7-pg18`、`rustfs/rustfs:1.0.4`。

## 表格事實、維度對齊與結構化查詢（V11～V14，M3）

- **表格入庫（V11，`TableFactStore`）**：`doc_table`（一表一筆，含溯源、分類、驗證）、`table_fact`（一格一筆，標籤為 JSONB 路徑）；`document.table_status` 狀態機 PENDING → EXTRACTING → EXTRACTED／SKIPPED／FAILED，`table_parsed_id` 與解析結果不同時會重新領取。事實寫入用 `NamedParameterJdbcTemplate.batchUpdate`。
- **專案種類與維度定義（V12，`ProjectSchemaStore`）**：以 `(project_id, code)` 為穩定鍵 upsert（保留 id），刪除明確處理，每項變動寫入 `project_schema_audit`。
- **維度對齊與指標（V13、V14，`TableFactStore`）**：`document.align_status` 狀態機 PENDING → ALIGNING → ALIGNED／FAILED（表格已 EXTRACTED 才領取）。對齊結果寫入 `doc_table.category_code` 與 `table_fact` 的 `dimensions`（JSONB）、`is_total`、`std_value`、`std_unit`、`indicator`（V14）。專案定義或字典修改時呼叫 `resetAlign(projectId)` 重設為 PENDING 並清除未處理的 `alignment_candidate`。
- **檢視與結構化查詢（`FactQueryStore`）**：通用檢視 `v_table_fact`（V13、V14 重建，攤平標籤並帶出 `category_code`、`dimensions`、`indicator`、`std_value` 等）；`v_fact_<領域>` 由 api 啟動時依領域設定建立（`TableFactStore.createDomainView`，領域代號限小寫英數與連字號）。`FactQueryStore` 只接受結構化條件並以白名單檢查維度代碼，彙總查詢一律強制依 `indicator, std_unit` 分組；注意不要在 SQL 中使用 jsonb 的 `?` 運算子（會被 JDBC 當成參數佔位，改用 `dimensions -> :k IS NOT NULL`）。

## 對齊候選標籤的寫入順序（2026-11-09）

- `TableFactStore.upsertCandidates` 批次 upsert 前依標籤排序（`lockOrder`）。同專案多份文件同時對齊時，不排序會以不同順序鎖同一批 `alignment_candidate` 列而死結（線上曾發生 PessimisticLockingFailureException，該文件對齊標記 FAILED 且不會自動重試）。
