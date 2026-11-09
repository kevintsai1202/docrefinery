# mcp 模組（M4 MCP 工具）

## 責任與邊界

- 放：對外的 MCP 工具（`@McpTool`，`DocrefineryTools`）與執行環境介面 `McpEnvironment`。
- 不放：查詢邏輯（在 pipeline 的 `TableDataService`、`DocumentSearchService`）、Spring Boot 設定與 MCP 伺服器組裝（在 api 的 `McpConfig` 與 `spring-ai-starter-mcp-server-webmvc`）。
- 工具與 REST API 呼叫同一套服務，結果一致；只接受結構化條件，不接受 SQL。

## 可相依

core、storage、llm、pipeline（不可相依 api；租戶、專案、設定頁門檻由 api 實作 `McpEnvironment` 提供）。

## 建置與測試

```powershell
mvn -pl mcp -am clean test 2>&1 | Tee-Object -FilePath logs/mvn-mcp.log
```

實機煙霧測試（應用程式需在 8090 執行）：`python scripts/mcp-smoke.py <專案 id> "<問題>"`，摘要寫入 `logs/mcp-smoke.txt`。

## 慣例與陷阱

- 端點 `/mcp`（Streamable HTTP），設定在 api 的 `application.yml` 的 `spring.ai.mcp.server`。
- 工具名稱是對外契約（外部 AI 依名稱呼叫），改名要同步改 `DocrefineryToolsTest.toolNamesAreStable`。
- 工具說明要寫清楚使用順序與限制（例如分數接近時先問使用者、數字以 query_table_facts 為準）。
- LLM 呼叫工具時的參數與回傳由 llm 的 `AuditingChatModel` 遮罩並記錄稽核。

## 查詢 agent 的補資料步驟（2026-11-09）

- `QueryAgent.enrich`：查表格事實只給 FACT／TREND 題；圖譜補代表文件與問題類型無關，由 `GraphCoverage` 的觸發條件（問題提到多個地區或年度）決定。原本整段被問題類型擋掉，比較題（Jev 常判成 SECTION）的「關聯資料」一律略過。測試 `QueryAgentEnrichTest`。
