package io.docrefinery.pipeline.search;

/**
 * 檢索層級，由窄到寬。
 */
public enum Tier {
    /** 專案內、指定議題（依該文件的議題歸類篩選）。 */
    PROJECT_TOPICS,
    /** 專案內、不限議題。 */
    PROJECT,
    /** 租戶全庫（前面層級結果不足時才擴大；結果可能來自其他專案）。 */
    TENANT
}
