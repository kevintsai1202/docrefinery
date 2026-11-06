在 JVM 生態系中採用 [**Spring AI**](https://docs.spring.io/spring-ai/reference/api/vectordbs.html) **\+ [Embabel](https://github.com/embabel/embabel-agent)** 來處理幾百份縣市報告與全局分析，其實比純 Python 腳本更具工程優勢——因為 [Embabel](https://docs.embabel.com/) 主打強型別領域模型（Domain-Integrated Context Engineering, DICE）與 **GOAP（目標導向行動規劃）**，能把「查 SQL 表格」、「走訪輕量圖譜」與「跨縣市彙整」拆成型別安全的 @Action 步驟，由框架自動規劃執行路徑，而不必手寫複雜的 Agent 狀態機。

### **1\. Spring AI \+ Embabel 輕量雙軌架構分工**

在這個技術棧下，完全不需要額外架設 Neo4j，只需一套 **PostgreSQL（搭配 [PGvector](https://docs.spring.io/spring-ai/reference/api/vectordbs/pgvector.html)）** 結合 JVM 記憶體圖庫 [**JGraphT**](https://jgrapht.org/) 即可完成：

| 架構層級 | 採用的 JVM 技術元件 | 在「縣市報告全局分析」中的具體職責 |
| :---- | :---- | :---- |
| **文件解析層** | [**Docling Java**](https://github.com/docling-project/docling-java) 或 [**Docling Serve**](https://github.com/docling-project/docling-serve) | 將 PDF/Word 報告解析為結構化 JSON，把表格抽出轉寫入關聯式資料表，將內文段落轉為帶有 city、year、topic 標籤的 Spring AI Document |
| **數據與向量底座** | [**Spring AI PGvector**](https://docs.spring.io/spring-ai/reference/api/vectordbs/pgvector.html) \+ Spring JdbcClient | 同一個 PostgreSQL 實例同時存放「各縣市正規化統計表（供 SQL 聚合）」與「內文/章節摘要向量（透過 [Spring AI Filter](https://docs.spring.io/spring-ai/docs/current/api/org/springframework/ai/vectorstore/filter/Filter.html) 依縣市與議題過濾）」 |
| **輕量記憶體圖譜** | [**JGraphT**](https://jgrapht.org/)（Spring @Service 單例） | 在 JVM 記憶體維護「縣市 ↔ 議題 ↔ 政策實體 ↔ 預計算章節摘要 ID」的有向圖（幾百份報告僅數萬個節點，佔用記憶體極小，可隨時持久化至資料庫） |
| **Agent 規劃與編排** | [**Embabel Agent Framework**](https://github.com/embabel/embabel-agent) | 利用 @Agent、@Action 與 @AchievesGoal 定義強型別的查詢分解、SQL 統計、圖譜鄰居擴展與最終全局報告合成 |

### **2\. 如何用 Embabel 實作「輕量建圖」與「模型分流降本」**

> * **利用 PromptRunner.createObject() 進行強型別實體與摘要抽取**：在入庫階段，直接定義 Java Record（例如  record SectionExtraction(String summary, List\<String\> policyEntities, List\<String\> relatedMetrics) {}），透過 [Embabel Core Types](https://hub.embabel.com/reference/types) 的 PromptRunner.createObject(...) 讓 LLM 一次性輸出某縣市某章節的 200 字摘要與關鍵實體，直接寫入 [JGraphT](https://jgrapht.org/) 圖譜與向量庫。  
> * **透過 Embabel Role Routing 混用高低階模型省錢**：在設定檔配置 embabel.models.roles（參考 [Embabel 模型角色設定](https://daily.dev/posts/building-ai-agents-using-java-and-embabel-h2o7hds9h)），將建圖階段的實體抽取與單一縣市章節摘要指派給 cheaper / faster 角色（如本地 Ollama 模型或 Flash 級別模型），僅在最後跨縣市全局綜合分析時切換至高階推理模型。

### **3\. Embabel 全局分析 Agent 核心設計流程**

透過 [Embabel 的 GOAP 規劃器](https://www.baeldung.com/java-embabel-agent-framework)，你只需要定義各階段的**輸入與輸出 Domain Record**，Embabel 就會自動從 UserInput 推導出「先解析查詢維度 ➔ 平行查 SQL 表格與圖譜摘要 ➔ 彙整全局報告」的執行鏈：

Java  
@Agent(description \= "跨縣市分析報告之表格統計與圖譜全局彙整 Agent")  
public class CityReportGlobalAgent {

    // Step 1: 將使用者問題解析為目標縣市清單、議題節點與需要的統計指標  
    @Action  
    public QueryPlan analyzeQuery(UserInput input, OperationContext ctx) {  
        return ctx.promptRunner().createObject(  
            "解析使用者問題涉及的縣市(若為全台/六都請展開)、核心議題與表格統計指標: " \+ input.getContent(),  
            QueryPlan.class  
        );  
    }

    // Step 2a (SQL 軌道): 針對結構化表格執行跨縣市聚合查詢 (確定性程式碼或搭配 @Tool)  
    @Action  
    public TabularSummary fetchCityMetrics(QueryPlan plan, CityMetricsSqlService sqlService) {  
        return sqlService.aggregateMetricsAcrossCities(plan.cities(), plan.metrics());  
    }

    // Step 2b (輕量 Graph 軌道): 從 JGraphT 找出「縣市-議題」摘要節點與 1-hop 關聯實體，再由 VectorStore 取出對應內容  
    @Action  
    public GraphContext retrieveGraphContext(QueryPlan plan, JGraphTService graphService, VectorStore vectorStore) {  
        List\<String\> summaryDocIds \= graphService.findSummaryAndNeighborChunkIds(plan.cities(), plan.topics());  
        return new GraphContext(vectorStore.similaritySearch(  
            SearchRequest.builder().filterExpression(buildIdFilter(summaryDocIds)).topK(30).build()  
        ));  
    }

    // Step 3 (達成目標): 結合精確表格數據與各縣市圖譜脈絡，產出最終全局分析報告  
    @Action  
    @AchievesGoal(description \= "產出結合各縣市統計表格與政策脈絡的全局分析報告")  
    public GlobalAnalysisReport synthesizeReport(  
            QueryPlan plan, TabularSummary sqlData, GraphContext graphData, OperationContext ctx) {  
        return ctx.promptRunner().createObject(  
            String.format("請根據以下跨縣市統計數據：%s 與各縣市圖譜摘要脈絡：%s，針對「%s」撰寫全局分析報告。",  
                sqlData, graphData, plan.originalQuestion()),  
            GlobalAnalysisReport.class  
        );  
    }  
}

### **4\. 這個設計的三個關鍵實務技巧**

> * **避免把 SQL 查詢交給 LLM 自由發揮**：各縣市的統計表格入庫後，建議將常見的跨縣市聚合邏輯封裝成 Spring Service 或 [Embabel In-Process Tools](https://hub.embabel.com/reference/tools)（以 @Tool 標註），讓 fetchCityMetrics 傳入型別化的縣市與指標參數直接透過 JdbcClient 查詢，既能防止 SQL Injection，也能確保全台灣 22 縣市加總或排名零誤差。  
> * **利用圖譜做「確定性檢索過濾」而非全文暴力搜尋**：如果使用者問「比較北北基桃的交通瓶頸」，單靠向量搜尋很容易漏掉某個縣市（例如 Top-20 全都是台北市的段落）；透過 JGraphTService 先在圖譜上定位 台北市、新北市、基隆市、桃園市 四個節點下的 交通 摘要節點 ID，再用 [Spring AI Metadata Filter](https://docs.spring.io/spring-ai/reference/api/vectordbs.html) 精準拉出這四個縣市各自的摘要區塊，就能保證每個縣市在 Context 中都有均等的代表性。  
> * **支援按需下鑽（Iterative Drill-down）**：若某個縣市的預計算摘要不足以回答細節，可以在 Embabel 中多定義一個帶有條件（Condition）的 @Action，當發現特定縣市缺乏細部數據時，才從 [JGraphT](https://jgrapht.org/) 沿著政策實體邊（Edge）往下抓 1-hop 的原始段落 Chunk。

你們目前的資料庫環境已經有使用 **PostgreSQL（PGvector）** 嗎？另外，你希望這幾百份報告中的**表格欄位在匯入時固定成統一的寬表/EAV 結構**，還是讓每份報告保留各自的動態表格 Schema？我可以針對你的資料庫配置補充具體的資料表與圖譜節點 Schema 設計。