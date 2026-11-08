# RAG 生成與 Embabel 查詢 agent（2026-11-08）

目標：站內問答從「只有檢索」補到「檢索 → 篩選 → 擴展 → 預算 → 生成」，以 Embabel 編排，每階段數據可即時看到。
順序：階段 1 → 2 → 3 → 4，每階段完成 commit 並回報；階段 5（GraphRAG）在前四階段後。

## 階段 1：摘要層（主 pipeline，確定性）

- 解析、切塊完成後，以 LLMGateway 產生**章節摘要**（依切塊的 `heading_path` 分組）與**文件摘要**（由章節摘要合成）。
- 新表 `chunk_digest`：類型（SECTION／DOCUMENT）、章節路徑、涵蓋的切塊 id（jsonb）、摘要、估計 token 數、向量。
  切塊經 `chunk_ids @>` 找到所屬章節摘要（章節不一定連續），再找文件摘要（父子關係）。
- 狀態欄 `parsed_document.digest_status`（PENDING → DIGESTING → DIGESTED／FAILED），既有文件預設 PENDING，**全部補做**。
- 處理進度頁新增「章節與文件摘要」階段。
- 設定：章節分組深度、每次輸入上限字數、是否啟用。
- 品質檢查（Jev）：「數字與敘述有原文依據」「涵蓋主要結論」兩題 Noul，不合格重寫一次、仍不合格標待審（V17）。既有摘要由 worker 補檢查（只呼叫 Jev）。

## 階段 2：檢索服務（每步可開關）

決策（2026-11-08）：章節與文件摘要維持中立、不依專案改寫；專案聚焦放在查詢時（關鍵字比對專案指標與清單、Jev 題目帶議題、生成提示詞帶議題與指標定義）。摘要提示詞加「保留指標名稱、數字與單位」。

1. 關鍵字抽取：Jev 或 LLM，候選詞比對專案指標、維度值與同義詞。
2. 混合檢索：向量（不設 top-k，以相似度門檻）＋關鍵字，合併去重。
3. 篩選：(a) Jev 判斷「切塊是否含問題要的資料」(b) rerank（`.env` 的 `RERANK_MODEL`）粗篩＋Jev (c) 只 rerank。
4. 擴展：Jev 判斷給切塊、章節、文件摘要、議題摘要（topic_summary，專案專屬）或整份文件。
5. token 預算：超過時降級為摘要或只取相關章節。

## 階段 3：篩選方式評測

11 份報告、20～30 題標準答案；比較找回率、精確度、延遲、token，產出建議門檻與預設方式（設定讓使用者選）。

## 階段 4：Embabel 查詢 agent

- 各步驟為 action，依設定組合路徑；每步記錄命中數、篩選後數量、擴展 token、送 LLM token，經時間軸 SSE 即時顯示。
- 反問：資訊不明確時以**選項**回問（附「其他，自行填寫」），補充後重新決定路徑。
- 生成附引用的回答，經 LLMGateway（遮罩、稽核，只送文字）。

## 階段 5：輕量 GraphRAG

跨多份文件的趨勢題（例如十年趨勢）走圖譜路徑，依 [GraphRAG 整合規劃](2026-11-06-GraphRAG-整合規劃.md)；由問題類型判斷路徑。

## 階段 2 詳細設計（2026-11-08）

服務 `RetrievalPipeline`（pipeline/retrieval），每步可由設定開關，每步記錄 `RetrievalTrace`（命中數、剩餘數、估計 token、耗時），之後直接接 Embabel 與時間軸。
API：`POST /api/v1/projects/{id}/retrieve {question, overrides}` → 送 LLM 的內容（附來源）＋ trace。

1. 關鍵字：LLM（結構化輸出）從問題抽詞 → 對照專案詞彙（指標名稱、維度值與同義詞、議題名稱）正規化；問題原文直接命中詞彙者也納入。
2. 檢索（各自設上限只為保護資料庫，篩選靠分數）：
   - 向量：切塊向量，相似度 ≥ `retrieval.vector-min-score`
   - 摘要向量：chunk_digest（章節、文件摘要），相似度 ≥ 同門檻；命中摘要帶出其切塊
   - 關鍵字：每個關鍵字 ILIKE＋trigram
   合併去重（記錄每塊由哪條軌道命中）。
3. 篩選（`retrieval.filter`）：JEV（每塊 Noul「是否含回答問題所需資料」）／RERANK_JEV（Voyage rerank 粗篩後 Jev）／RERANK（只用 rerank 分數），各有門檻。
4. 擴展（Jev Choice，整題一次）：精確段落／整個章節／文件摘要＋議題摘要／整份文件；表格命中時附表格摘要 JSON。
5. 預算（`retrieval.token-budget`）：超過時依序降級（整份文件→相關章節→章節摘要→文件摘要），trace 記錄降級。

## 階段 4 詳細設計（2026-11-08）

Embabel 1.5.4（embabel-agent-starter，只含 platform autoconfigure，不帶模型供應商）。查詢 agent 放 mcp 模組（`io.docrefinery.mcp.agent`），由 api 啟動。
LLM 一律走 `LlmGateway`（遮罩、稽核），不用 Embabel 的 `context.ai()`；Embabel 只負責規劃與執行 action（GOAP 依型別串接）。

**黑板上的型別**
- `QueryRequest`（專案、問題、補充回答、指定策略）
- `QuestionAnalysis`（問題類型 FACT／SECTION／TREND／FULL，Jev Choice；缺的條件：期間、地區…）
- `Clarification`（反問：題目、選項、可自填）—— 與 `Answer` 同為結果的一種（`QueryOutcome`）
- `StrategyChoice`（策略名稱＋RetrievalOptions；策略為設定頁的命名組合，專案可覆寫）
- `Retrieved`（RetrievalPipeline.Result）
- `Answer`（回答、引用〔文件、頁碼〕、Jev 依據檢查、token）

**Action**
1. analyze：問題類型（Jev）、缺的條件（Jev Noul：未指定期間／地區且專案資料有多期／多地區）。
2. clarify（缺條件時）：從專案資料取可選的期間、地區做選項，回 `Clarification`；使用者回答後以新的請求帶補充重跑（無狀態，不讓 process 停在 WAITING）。
3. chooseStrategy：問題類型 → 策略（可在設定頁改對應，或指定固定策略）。
4. retrieve：RetrievalPipeline。結果為空或被截斷時，`broaden` action 換較寬的策略重試（有成本，最多一次）。
5. generate：LLMGateway 依內容回答，逐句以〔n〕引用；Jev 檢查依據，低於門檻標註。
每個 action 可由設定 `query.actions.<name>` 關閉（以 @Condition 讀設定）。

**可見性**：`AgenticEventListener` 收 action 開始／結束事件，寫入 `query_run`／`query_step`（含檢索 trace、token），SSE 推送；畫面另做查詢頁。

