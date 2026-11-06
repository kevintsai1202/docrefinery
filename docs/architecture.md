# Docrefinery 架構圖（2026-11-06 現況）

實線＝已完成（M1、M2a）；虛線＝規劃中。VS Code（Markdown Preview Mermaid Support）或 GitHub 可直接顯示。

## 1. 系統全貌

```mermaid
flowchart LR
  user([使用者／瀏覽器])
  agent([對話 Agent]):::plan

  subgraph app["Docrefinery 應用（Spring Boot 4.1.1，port 8090）"]
    direction TB
    viewer["線上檢視工具<br/>/viewer/index.html<br/>marked + DOMPurify + 沙盒 iframe"]
    rest["REST API<br/>上傳／任務／摘要／Markdown／取圖"]
    intake["上傳受理<br/>UploadPolicy：依內容判斷格式、大小上限"]
    worker["背景解析 worker<br/>認領任務 → 分批（每批 5 頁）→ 合併"]
    offload["ImageOffloader<br/>圖片移出資料庫"]
    md["MarkdownRenderer<br/>UnifiedDoc → MD"]
    credit["點數 Gateway（M2b）"]:::plan
    llm["LLMGateway（M2c）"]:::plan
    pipeline["清洗入庫 pipeline（M3）<br/>分類 → 對齊 → 驗證"]:::plan
    enrich["向量與圖譜豐富化（M3.5）<br/>MD 切塊、摘要／實體抽取"]:::plan
    graphsvc["graph（M3.5）<br/>JGraphT 記憶體圖譜"]:::plan
    mcp["MCP Server（M4）<br/>全局分析 agent：SQL 軌道＋圖譜軌道"]:::plan
  end

  subgraph engines["解析引擎（本地容器，黑盒子）"]
    docling["docling-serve CPU 1.38.2<br/>port 5001<br/>OCR：RapidOCR"]
    mineru["MinerU 4.0<br/>需 GPU，僅 adapter 單元測試"]:::plan
  end

  subgraph data["儲存"]
    pg[("PostgreSQL 17 + pgvector<br/>port 5433<br/>parse_task／parse_task_batch／parsed_document")]
    s3[("RustFS（S3 相容）<br/>port 9000<br/>sources/ 原始檔、images/ 圖片")]
  end

  cloud["雲端 LLM（只收解析後片段）"]:::plan

  user --> viewer --> rest
  user --> rest
  rest --> intake --> s3
  intake --> pg
  worker --> pg
  worker -->|"取原始檔"| s3
  worker -->|"HTTP /v1/convert/file<br/>頁範圍"| docling
  worker -.-> mineru
  worker --> offload --> s3
  rest --> md
  rest -->|"取圖"| s3
  rest -.-> credit
  pipeline -.-> llm -.-> cloud
  pipeline -.-> pg
  agent -.-> mcp -.-> pg
  pipeline -.-> enrich -.-> llm
  enrich -.-> graphsvc -.-> pg
  mcp -.-> graphsvc

  classDef plan stroke-dasharray: 5 5,color:#888;
```

## 2. 模組相依（Maven 多模組）

```mermaid
flowchart BT
  core["core<br/>UnifiedDoc、ParserAdapter、ObjectStore、<br/>TaskStatus、MarkdownRenderer、TextEmbedder"]
  adapters["adapters<br/>DoclingAdapter、MinerUAdapter、PdfPageCounter"]
  storage["storage<br/>JPA + Flyway、S3ObjectStore"]
  api["api<br/>Spring Boot 應用"]
  pipeline["pipeline（M3）"]:::plan
  llm["llm（M2c）"]:::plan
  audit["audit（M3，Embabel）"]:::plan
  mcp["mcp（M4）"]:::plan
  graphm["graph（M3.5）"]:::plan
  graphm -.-> core
  graphm -.-> storage
  mcp -.-> graphm

  adapters --> core
  storage --> core
  api --> core
  api --> adapters
  api --> storage
  llm -.-> core
  pipeline -.-> core
  pipeline -.-> llm
  pipeline -.-> storage
  audit -.-> core
  audit -.-> llm
  audit -.-> storage
  mcp -.-> core
  mcp -.-> storage
  mcp -.-> llm

  classDef plan stroke-dasharray: 5 5,color:#888;
```

## 3. 上傳到解析完成的流程

```mermaid
sequenceDiagram
  autonumber
  participant U as 使用者
  participant A as REST API
  participant S as RustFS
  participant DB as PostgreSQL
  participant W as 解析 worker
  participant D as docling-serve

  U->>A: POST /api/v1/documents（multipart）
  A->>A: UploadPolicy 檢查格式／大小（415／413）
  A->>S: 存 sources/{sha256}（已存在略過）
  A->>DB: 快取命中？→ 直接 PARSED<br/>同檔排隊中？→ 回同一任務<br/>否則建立 QUEUED 任務
  A-->>U: 202 + 任務
  loop 每 5 秒
    W->>DB: FOR UPDATE SKIP LOCKED 認領（租約 20 分）
    W->>S: 取原始檔
    W->>W: PDFBox 讀頁數 → 切批
    loop 每批 5 頁
      W->>D: /v1/convert/file（page_range）
      D-->>W: DoclingDocument JSON
      W->>W: 轉 UnifiedDoc、圖片另存
      W->>S: images/{sha256}/p{頁}-{序}.png
      W->>DB: 存批次、更新進度、續租
    end
    W->>DB: 合併 → parsed_document（issues 由 DB 產生欄位），任務 PARSED
  end
  U->>A: GET /viewer/index.html?doc={id}
  A-->>U: 摘要 + Markdown + 圖片
```
