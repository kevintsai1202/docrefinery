import { defineConfig, devices } from '@playwright/test';

/**
 * Docrefinery 線上檢視工具的瀏覽器端測試設定。
 *
 * 前置條件：應用已在執行（mvn -pl api spring-boot:run，預設 http://localhost:8090），
 * 文件檢視測試另需 docling-serve、PostgreSQL、RustFS（docker compose）與 samples/raw/p16-17.pdf。
 * 位址可用環境變數 DOCREFINERY_URL 覆寫。本設定不負責啟動應用。
 */
export default defineConfig({
  testDir: './tests',
  outputDir: './test-results',
  // 文件檢視測試可能要等 docling 解析（CPU 約 45 秒）
  timeout: 6 * 60 * 1000,
  expect: { timeout: 15_000 },
  fullyParallel: false,
  workers: 1,
  reporter: [['list']],
  use: {
    baseURL: process.env.DOCREFINERY_URL ?? 'http://localhost:8090',
    viewport: { width: 1400, height: 900 },
    trace: 'retain-on-failure',
  },
  projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'], viewport: { width: 1400, height: 900 } } }],
});
