# docrefinery-llm — 模組指引

跨模組規則見 [../CLAUDE.md](../CLAUDE.md)；本檔只談 llm 自身，單獨開發 llm 時讀這份即可。

## 責任與邊界

llm 是**所有對外 AI 呼叫的唯一出口**。每次出境都先遮罩，再寫一筆稽核紀錄。

**放這裡**
- `audit`：`Masker`／`Maskers`（目前一條規則：台灣身分證字號）、`AiCallRecord`、`AiCallRecorder` 介面、`CallAuditor`、`AiCallException`。
- `chat`：
  - `AuditingChatModel`：Spring AI `ChatModel` 的裝飾器，負責遮罩、稽核，空回應視為失敗。Embabel 之後也注入它，稽核不會被繞過。
  - `LlmGateway`：依 `ModelRole` 選推理強度，用 JSON schema（strict）約束輸出；壞 JSON 或空回應時重試一次。
  - `AiCallContext`：用途與關聯 ID 的 ThreadLocal。
- `jev`：`JevClient`（Choice／Noul；`relevance` 用於重排，每個候選送一個 Noul 請求，平行送、數量有上限）。
- `embedding`：`VoyageEmbedder`，實作 core 的 `TextEmbedder`。

**不放這裡**
- 資料庫存取。稽核紀錄透過 `AiCallRecorder` 介面交給 api，由 api 接到 storage 的 `ai_call_log`（V3）。
- Spring Bean 設定。組裝在 api 的 `AiConfig`。
- 切塊、摘要流程、rerank 流程編排（屬 pipeline）；Embabel agent（屬 audit／mcp）。

## 相依

- 專案內：core。
- 外部：`spring-ai-openai` 2.0.1（版本見根 pom 的 `spring-ai.version`）、`spring-web`（RestClient）、Jackson 3。

## 建置與測試（PowerShell 7，於專案根目錄）

```powershell
mvn -pl llm -am clean test 2>&1 | Tee-Object -FilePath logs/mvn-llm.log
```

真實供應商驗證（`ProvidersLiveTest`）會產生費用。先把根目錄 `.env` 載入環境變數，未設定的供應商會自動略過：

```powershell
Get-Content .env | Where-Object { $_ -match '^[A-Z_]+=' } | ForEach-Object { $k, $v = $_ -split '=', 2; Set-Item "env:$k" $v }
mvn -pl llm -am clean test "-Dtest=ProvidersLiveTest" "-Dsurefire.failIfNoSpecifiedTests=false" 2>&1 | Tee-Object -FilePath logs/mvn-llm-live.log
```

## 慣例與已知陷阱

- **稽核預設不存原文**，只存遮罩後輸入的 SHA-256 與長度。`docrefinery.ai.store-content=true` 才存，存的也是遮罩後內容。log 不得印出請求內容或 Authorization 標頭。
- **Muse Spark 是推理模型**：推理 token 也算在 completion。額度不足時可見輸出可能為空，一律視為失敗並重試一次。2026-11-06 實測：minimal 約 3.4 秒、295 token；high 約 10 秒、1,179 token。所以抽取與摘要用 minimal，綜合用 medium。
- **重試只在一層做**：OpenAiChatModel 設 `maxRetries(0)`，由 `LlmGateway` 控制，避免重試次數疊加。Jev 只對 429、5xx、連線錯誤重試一次；Voyage 目前不重試，失敗直接丟出（建索引會標記 FAILED）。
- **Jev**：問題 ID 不會送給模型，instructions 要寫完整語意。Noul 接近 0.5 表示「是／否機率相近」，不是「中等程度」。官方限速 1200 rpm，平行數由 `max-concurrency` 控制。
- **Voyage**：明確送 `output_dimension`，並檢查回傳維度。換模型或維度都要重建向量索引（`modelId()` 會記在向量旁）。
- **政府專案**不得使用中國製模型（例如 bge），向量模型以 `TextEmbedder` 介面替換。
