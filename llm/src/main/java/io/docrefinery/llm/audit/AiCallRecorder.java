package io.docrefinery.llm.audit;

/**
 * 稽核紀錄的寫入端。llm 模組不碰資料庫，實作由 api 接到 storage 的 ai_call_log。
 * 實作須自行處理例外；寫紀錄失敗不應中斷 AI 呼叫（呼叫端仍會 catch 防護）。
 */
@FunctionalInterface
public interface AiCallRecorder {

    void record(AiCallRecord record);
}
