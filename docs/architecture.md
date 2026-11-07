# Docrefinery 架構圖（2026-11-07 現況）

實線＝已完成（M1、M2a、M2c、M3 表格入庫／種類維度定義／對齊／結構化查詢、M3.5 切塊入庫／議題歸類／摘要）；虛線＝規劃中。VS Code（Markdown Preview Mermaid Support）或 GitHub 可直接顯示。

## 1. 系統全貌

```mermaid
flowchart LR
  user([使用者／瀏覽器])
  agent([對話 Agent]):::plan

  subgraph app["Docrefinery 應用（Spring Boot 4.1.1，port 8090）"]
    direction TB
    viewer["線上檢視工具<br/>/viewer/index.html"]
    projui["專案與定義頁<br/>/projects/index.html<br/>/projects/schema.html"]
    setui["執行期設定頁<br/>/settings/index.html"]
    rest["REST API<br/>上傳／任務／文件／專案／領域／設定"]
    dataq["表格資料查詢 API<br/>/api/v1/projects/{id}/data/*<br/>catalog／query／indicators/resolve／source"]
    intake["上傳受理<br/>UploadPolicy；上傳即建立文件 id"]
    worker["背景解析 worker<br/>認領任務 → 分批（每批 5 頁）→ 合併"]
    offload["ImageOffloader<br/>圖片移出資料庫"]
    md["MarkdownRenderer<br/>UnifiedDoc → MD"]
    profiles["領域設定與範本<br/>profiles/*.yaml、domain-templates/*.json"]
    suggest["AI 建議議題<br/>TopicSuggester"]
    indexer["背景建索引 worker<br/>結構切塊（表格只留說明）→ 覆蓋率檢查 → 向量化"]
    search["多層檢索 /api/v1/search<br/>專案＋議題 → 專案 → 全庫<br/>雙軌＋Jev 重排＋表格塊指引"]
    llm["llm：LLMGateway<br/>遮罩、稽核、重試"]
    credit["點數 Gateway（M2b）"]:::plan
    tablew["背景表格入庫 worker（M3）<br/>TableExtractor → TableNormalizer → TableClassifier"]
    alignw["背景表格對齊 worker（M3）<br/>TableCategorizer → TableAligner → 待確認標籤"]
    classifier["議題歸類 worker<br/>每個切塊 Jev Choice（議題＋其他）<br/>低信心／其他 → 待審"]
    summarizer["摘要 worker<br/>報告×議題分段摘要＋引用白名單<br/>Jev 支持檢查"]
    auditag["audit（M3）<br/>Embabel 稽核 agent"]:::plan
    classify["實體抽取（M3.5）"]:::plan
    graphsvc["graph（M3.5）<br/>JGraphT 記憶體圖譜"]:::plan
    mcp["MCP Server（M4）<br/>@McpTool＋全局分析 agent"]:::plan
  end

  subgraph engines["解析引擎（本地容器，黑盒子）"]
    docling["docling-serve CPU 1.38.2<br/>port 5001<br/>OCR：RapidOCR"]
    mineru["MinerU 4.0<br/>需 GPU，僅 adapter 單元測試"]:::plan
  end

  subgraph data["儲存"]
    pg[("PostgreSQL 18 + pgvector 0.8.7（port 5433，V1～V14）<br/>project／project_topic／document／chunk_topic／topic_summary<br/>parse_task／parsed_document／document_chunk（vector 1024）<br/>doc_table／table_fact／v_table_fact／v_fact_*<br/>project_table_category／project_dimension／alignment_candidate<br/>setting_value／setting_audit／ai_call_log")]
    s3[("RustFS（S3 相容，port 9000）<br/>sources/ 原始檔、images/ 圖片")]
  end

  subgraph cloud["雲端 AI（只收解析後片段，經 llm 遮罩與稽核）"]
    muse["Muse Spark（LLM）"]
    jev["Jev（分類／重排／指標評分）"]
    voyage["Voyage（向量）"]
  end

  user --> viewer --> rest
  user --> projui --> rest
  user --> setui --> rest
  user --> rest
  user --> dataq
  rest --> intake --> s3
  intake --> pg
  worker --> pg
  worker -->|"取原始檔"| s3
  worker -->|"HTTP /v1/convert/file<br/>頁範圍"| docling
  worker -.-> mineru
  worker --> offload --> s3
  rest --> md
  rest -->|"取圖"| s3
  rest --> profiles
  rest --> suggest --> llm
  indexer --> pg
  indexer --> llm
  search --> pg
  classifier --> pg
  classifier --> llm
  summarizer --> pg
  summarizer --> llm
  tablew --> pg
  tablew --> llm
  alignw --> pg
  alignw --> llm
  dataq --> pg
  dataq --> llm
  search --> llm
  llm --> muse
  llm --> voyage
  llm --> jev
  llm -->|"ai_call_log"| pg
  rest -.-> credit
  auditag -.-> llm
  auditag -.-> pg
  classify -.-> llm
  classify -.-> graphsvc -.-> pg
  agent -.-> mcp -.-> search
  mcp -.-> dataq
  mcp -.-> graphsvc

  classDef plan stroke-dasharray: 5 5,color:#888;
```

## 2. 模組相依（Maven 多模組）

```mermaid
flowchart BT
  core["core<br/>UnifiedDoc、ParserAdapter、ObjectStore、TaskStatus、<br/>MarkdownRenderer、TextEmbedder、DomainProfile、TableRules"]
  adapters["adapters<br/>DoclingAdapter、MinerUAdapter、PdfPageCounter、<br/>PageLayoutProbe、TextLayerRows、OcrTextNormalizer"]
  storage["storage<br/>JPA + JdbcClient + Flyway（V1～V14）、S3ObjectStore、<br/>DocumentChunkStore、ChunkTopicStore、TopicSummaryStore、<br/>TableFactStore、FactQueryStore、ProjectSchemaStore、SettingStore"]
  llm["llm<br/>AuditingChatModel、LlmGateway、JevClient、<br/>VoyageEmbedder、RetryPolicy、Maskers"]
  pipeline["pipeline<br/>StructuralChunker、ChunkIndexer、ChunkClassifier、TopicSummarizer、<br/>HybridSearch、TieredSearch、FigureCaptionEnricher、<br/>TableExtractor、TableNormalizer、TableAligner、TableCategorizer、IndicatorResolver"]
  api["api<br/>Spring Boot 應用"]
  audit["audit（M3，Embabel）"]:::plan
  mcp["mcp（M4）"]:::plan
  graphm["graph（M3.5）"]:::plan

  adapters --> core
  storage --> core
  llm --> core
  pipeline --> core
  pipeline --> llm
  pipeline --> storage
  api --> core
  api --> adapters
  api --> storage
  api --> llm
  api --> pipeline
  graphm -.-> core
  graphm -.-> storage
  audit -.-> core
  audit -.-> llm
  audit -.-> storage
  mcp -.-> core
  mcp -.-> storage
  mcp -.-> llm
  mcp -.-> graphm

  classDef plan stroke-dasharray: 5 5,color:#888;
```

## 3. 上傳到全管線處理完成的流程

```mermaid
sequenceDiagram
  autonumber
  participant U as 使用者
  participant A as REST API
  participant S as RustFS
  participant DB as PostgreSQL
  participant W as 解析 worker
  participant D as docling-serve
  participant I as 建索引／歸類／摘要 worker
  participant T as 表格入庫／對齊 worker
  participant AI as 雲端 AI（Voyage／Jev／Muse）

  U->>A: POST /api/v1/documents（multipart，可帶 projectId）
  A->>A: UploadPolicy 檢查格式／大小（415／413）
  A->>S: 存 sources/{sha256}（已存在略過）
  A->>DB: 快取命中？→ 任務直接 PARSED<br/>同檔排隊中？→ 共用任務<br/>否則建立 QUEUED 任務；一律新增 document
  A-->>U: 202 {documentId, projectId, task}
  loop 解析 worker（每 5 秒）
    W->>DB: FOR UPDATE SKIP LOCKED 認領（租約 20 分）
    W->>S: 取原始檔並執行 PageLayoutProbe
    loop 每批 5 頁（依 OCR 需求拆子段）
      W->>D: /v1/convert/file（page_range）
      D-->>W: DoclingDocument JSON
      W->>W: 轉 UnifiedDoc、TextLayerRows、OCR 簡轉繁、圖片另存
      W->>DB: 存批次、更新進度、續租
    end
    W->>DB: 合併＋FigureCaptionEnricher＋ColumnLayout → parsed_document（PARSED）
  end
  par 敘述與語意軌道（建索引 → 歸類 → 摘要）
    I->>DB: 認領 parsed_document（INDEXING）
    I->>I: 結構切塊（表格只留說明）+ 覆蓋率檢查
    I->>AI: Voyage 向量化
    I->>DB: 寫 document_chunk（INDEXED），觸發歸類 PENDING
    I->>AI: Jev Choice 切塊議題歸類
    I->>DB: 寫 chunk_topic（CLASSIFIED），觸發摘要 PENDING
    I->>AI: Muse 分段摘要 + Jev Noul 支持檢查
    I->>DB: 寫 topic_summary（SUMMARIZED）
  and 結構化表格軌道（表格入庫 → 維度對齊）
    T->>DB: 認領 document（EXTRACTING）
    T->>T: TableExtractor + TableNormalizer 轉一格一筆事實並驗證
    T->>AI: 規則判不了時呼叫 Jev 分類表格型態
    T->>DB: 寫 doc_table／table_fact（EXTRACTED，align_status=PENDING）
    T->>DB: 認領對齊（ALIGNING），載入專案種類與維度字典
    T->>T: TableCategorizer + TableAligner（維度對齊、單位換算、指標清理）
    T->>DB: 更新 dimensions／indicator／std_value，累積 alignment_candidate（ALIGNED）
  end
  U->>A: 檢視工具 /viewer/index.html、多層檢索 /api/v1/search、數據查詢 /data/query
```
