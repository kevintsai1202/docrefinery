package io.docrefinery.api.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.docrefinery.llm.chat.LlmGateway;
import io.docrefinery.llm.chat.ModelRole;
import io.docrefinery.mcp.agent.QueryAgentPorts;
import io.docrefinery.pipeline.retrieval.RetrievalModels;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** 圖文報告排版：挑中樣板時照骨架排，沒挑中或樣板填不起來時用自由版型。 */
class ReportComposerTest {

    /** 〔1〕表格切塊：臺北市 71.3%、高雄市 65.4%。 */
    private static final List<RetrievalModels.Context> CONTEXTS = List.of(
            new RetrievalModels.Context("CHUNK", UUID.randomUUID(), "a.pdf", 3, 3, "表2", "臺北市｜71.3%\n高雄市｜65.4%",
                    40, UUID.randomUUID(), "TABLE", List.of("#/tables/1")));

    /** 照「兩期比較」骨架、數字都在資料裡的回覆。 */
    private static final String TEMPLATE_REPLY = """
            {"root":"r","elements":{
             "r":{"type":"Report","props":{"title":"兩市比較","summary":"臺北市較高〔1〕"},"children":["s1","s2"]},
             "s1":{"type":"Section","props":{"title":"主要變化"},"children":["d","h"]},
             "d":{"type":"Delta","props":{"label":"比率","before":{"label":"高雄市","value":65.4},"after":{"label":"臺北市","value":71.3},"unit":"%","source":1},"children":[]},
             "h":{"type":"Highlights","props":{"items":[{"title":"臺北市較高","text":"71.3%〔1〕"}]},"children":[]},
             "s2":{"type":"Section","props":{"title":"對照"},"children":["ch"]},
             "ch":{"type":"Chart","props":{"title":"比率","kind":"bar","unit":"%","categories":["臺北市","高雄市"],"series":[{"name":"比率","values":[71.3,65.4]}],"source":[1]},"children":[]}}}
            """;

    /** 自由版型的回覆（一段文字）。 */
    private static final String FREE_REPLY = """
            {"root":"r","elements":{"r":{"type":"Report","props":{"title":"回答","summary":null},"children":["s"]},
             "s":{"type":"Section","props":{"title":"說明"},"children":["p"]},
             "p":{"type":"Paragraph","props":{"text":"臺北市 71.3%〔1〕"},"children":[]}}}
            """;

    @SuppressWarnings("unchecked")
    private static Map<String, Object> rootProps(QueryAgentPorts.Report r) {
        Map<String, Object> spec = (Map<String, Object>) r.spec();
        Map<String, Object> els = (Map<String, Object>) spec.get("elements");
        return (Map<String, Object>) ((Map<String, Object>) els.get(spec.get("root"))).get("props");
    }

    @Test
    void 挑中樣板時照骨架排並記下版型() {
        LlmGateway llm = mock(LlmGateway.class);
        when(llm.text(eq(ModelRole.SYNTHESIS), anyString(), anyString(), any())).thenReturn(TEMPLATE_REPLY);
        QueryAgentPorts.Report r = new ReportComposer(llm).compose("t", "比較臺北市與高雄市的比率", "FACT", "臺北市較高〔1〕", CONTEXTS);
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(llm).text(eq(ModelRole.SYNTHESIS), anyString(), prompt.capture(), any());
        assertThat(prompt.getValue()).contains("依下列骨架", "\"hint\"").doesNotContain("精簡：通常 1～3 個 Section");
        assertThat(rootProps(r)).containsEntry("template", "two-period").containsEntry("templateName", "兩期比較");
        assertThat(r.note()).contains("版型：兩期比較");
    }

    @Test
    void 沒挑中樣板用自由版型() {
        LlmGateway llm = mock(LlmGateway.class);
        when(llm.text(eq(ModelRole.SYNTHESIS), anyString(), anyString(), any())).thenReturn(FREE_REPLY);
        QueryAgentPorts.Report r = new ReportComposer(llm).compose("t", "你好", "FACT", "臺北市 71.3%〔1〕", CONTEXTS);
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(llm).text(eq(ModelRole.SYNTHESIS), anyString(), prompt.capture(), any());
        assertThat(prompt.getValue()).contains("精簡：通常 1～3 個 Section");
        assertThat(rootProps(r)).doesNotContainKey("template");
    }

    @Test
    void 樣板填不起來時改用自由版型再排一次() {
        LlmGateway llm = mock(LlmGateway.class);
        when(llm.text(eq(ModelRole.SYNTHESIS), anyString(), anyString(), any())).thenReturn(FREE_REPLY);
        QueryAgentPorts.Report r = new ReportComposer(llm).compose("t", "比較臺北市與高雄市的比率", "FACT", "臺北市 71.3%〔1〕", CONTEXTS);
        // 第一次樣板模式（回覆沒有必要元素）、第二次自由版型
        verify(llm, times(2)).text(eq(ModelRole.SYNTHESIS), anyString(), anyString(), any());
        assertThat(r.spec()).isNotNull();
        assertThat(rootProps(r)).doesNotContainKey("template");
        assertThat(r.note()).contains("改用自由版型");
    }

    @Test
    void 指定樣板時照該樣板排_不論是否參與自動挑選() {
        LlmGateway llm = mock(LlmGateway.class);
        when(llm.text(eq(ModelRole.SYNTHESIS), anyString(), anyString(), any())).thenReturn(TEMPLATE_REPLY);
        // 問題本身挑不中樣板（「你好」），指定 two-period 仍照它排
        QueryAgentPorts.Report r = new ReportComposer(llm).composeWith("t", "two-period", "你好", "FACT", "臺北市較高〔1〕", CONTEXTS);
        assertThat(rootProps(r)).containsEntry("template", "two-period");
    }

    @Test
    void 指定樣板填不起來時不改用自由版型_回傳原因() {
        LlmGateway llm = mock(LlmGateway.class);
        when(llm.text(eq(ModelRole.SYNTHESIS), anyString(), anyString(), any())).thenReturn(FREE_REPLY);
        QueryAgentPorts.Report r = new ReportComposer(llm).composeWith("t", "two-period", "q", "FACT", "臺北市 71.3%〔1〕", CONTEXTS);
        assertThat(r.spec()).isNull();
        assertThat(r.note()).contains("必要元素不足");
        verify(llm, times(1)).text(eq(ModelRole.SYNTHESIS), anyString(), anyString(), any());
    }

    @Test
    void 指定自由版型_未知樣板丟錯() {
        LlmGateway llm = mock(LlmGateway.class);
        when(llm.text(eq(ModelRole.SYNTHESIS), anyString(), anyString(), any())).thenReturn(FREE_REPLY);
        QueryAgentPorts.Report r = new ReportComposer(llm).composeWith("t", ReportComposer.FREE, "比較臺北市與高雄市", "FACT", "臺北市 71.3%〔1〕", CONTEXTS);
        assertThat(rootProps(r)).doesNotContainKey("template");
        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> new ReportComposer(llm).composeWith("t", "nope", "q", null, "a", CONTEXTS))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 回答開頭的依據不足提醒不帶進報告() {
        assertThat(ReportComposer.answerBody("（依據不足：只找到一份）\n\n臺北市較高")).isEqualTo("臺北市較高");
        assertThat(ReportComposer.answerBody(null)).isEmpty();
    }
}
