package io.docrefinery.api.agent;

import com.embabel.agent.api.invocation.AgentInvocation;
import com.embabel.agent.core.AgentPlatform;
import io.docrefinery.mcp.agent.QueryModels.QueryOutcome;
import io.docrefinery.mcp.agent.QueryModels.QueryRequest;
import io.docrefinery.storage.query.QueryRunStore;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 查詢：建立執行紀錄後非同步交給 Embabel 查詢 agent，立即回傳 run id；畫面以 SSE 看每一步。
 */
public class QueryService {

    private static final Logger log = LoggerFactory.getLogger(QueryService.class);

    private final AgentPlatform platform;
    private final QueryRunStore runs;
    private final Clock clock;

    public QueryService(AgentPlatform platform, QueryRunStore runs, Clock clock) {
        this.platform = platform;
        this.runs = runs;
        this.clock = clock;
    }

    /**
     * 提問（非同步）。
     *
     * @param answers  對上一次反問的補充（{條件: 回答}）
     * @param strategy 指定策略（null 由 agent 依問題類型選）
     */
    public UUID ask(UUID projectId, String question, Map<String, String> answers, String strategy) {
        UUID runId = runs.create(projectId, question, answers, clock.instant());
        QueryRequest request = new QueryRequest(runId, projectId, question, answers == null ? Map.of() : answers,
                strategy);
        AgentInvocation.create(platform, QueryOutcome.class).invokeAsync(request).whenComplete((outcome, error) -> {
            if (error != null || outcome == null) {
                String msg = error == null ? "agent 沒有產生結果（規劃卡住）" : rootMessage(error);
                log.warn("查詢失敗 run={}: {}", runId, msg);
                runs.finish(runId, "FAILED", null, msg, clock.instant());
            } else {
                runs.finish(runId, "CLARIFY".equals(outcome.kind()) ? "CLARIFY" : "ANSWERED", outcome, null,
                        clock.instant());
            }
        });
        return runId;
    }

    private static String rootMessage(Throwable t) {
        Throwable r = t;
        while (r.getCause() != null && r.getCause() != r) {
            r = r.getCause();
        }
        return r.getClass().getSimpleName() + ": " + r.getMessage();
    }
}
