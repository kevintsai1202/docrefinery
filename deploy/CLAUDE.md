# deploy — 本機環境指引

跨模組規則見 [../CLAUDE.md](../CLAUDE.md)。本目錄不是 Maven 模組，只放 docker-compose 與環境設定。

## 內容

| 檔案 | 用途 |
| --- | --- |
| `docker-compose.yml` | 服務定義：docling-serve（CPU 版）、PostgreSQL + pgvector、RustFS（S3 物件儲存）；MinerU 區塊已註解 |
| `.env` | 可調整值：對外埠、docling-serve 同步等待上限、DB 名稱與帳密（僅本機開發用） |

## 調整設定

- **埠號與帳密只改 `.env`**，不要改 `docker-compose.yml`。compose 中的 `${變數:-預設值}` 只在 `.env` 缺漏時生效。
- compose 從「第一個 `-f` 檔案所在目錄」讀 `.env`，所以在專案根目錄執行 `docker compose -f deploy/docker-compose.yml ...` 會讀到 `deploy/.env`。
- 優先順序：殼層環境變數 > `.env` > compose 內預設值。臨時改埠可用 `$env:POSTGRES_HOST_PORT = '6543'`。
- 改完確認實際生效值，再重建容器：

```powershell
docker compose -f deploy/docker-compose.yml config
docker compose -f deploy/docker-compose.yml up -d
```

- 連動設定：
  - `DOCLING_HOST_PORT` 改了，adapters 整合測試的 `DOCLING_URL` 要跟著改。
  - `DOCLING_MAX_SYNC_WAIT`（秒）要小於 `DoclingSettings.readTimeout`（預設 15 分鐘），否則客戶端會先逾時。
- 正式環境的帳密不寫在 `.env`，改用機密管理。

## 服務

### docling-serve（主力解析引擎）

- 映像 `ghcr.io/docling-project/docling-serve-cpu:latest`，本機實際佔用約 7.6 GB。2026-11-06 實測版本 1.38.2。
- 健康檢查：`Invoke-RestMethod http://localhost:5001/health`；版本：`/version`。
- 啟動後首次轉換需載入模型，會比後續慢。
- 同步端點預設只等 120 秒，已用 `DOCLING_MAX_SYNC_WAIT=600` 放寬；CPU 版每頁約 25～42 秒，長文件請用頁範圍分批或改用非同步端點（尚未實作）。

### PostgreSQL + pgvector（M2 起使用）

- 映像 `pgvector/pgvector:0.8.7-pg18`（PostgreSQL 18 + pgvector 0.8.7），資料存在具名 volume `pgdata`（掛載於 `/var/lib/postgresql`，因 PG 18 官方映像的 `PGDATA` 為 `/var/lib/postgresql/18/docker`）。
- 本機 5432 已被其他專案的 `postgres-vector-db` 容器占用，預設對外 5433。

### RustFS（S3 相容物件儲存，M2 起存放原始檔）

- 映像 `rustfs/rustfs`，版本固定在 `.env` 的 `RUSTFS_VERSION`（目前 1.0.4，約 420 MB）。升級前先查 RustFS 的安全公告：1.0 之前出過多個嚴重 CVE（硬編碼 token、內嵌 HMAC 預設值等），雖已修復，仍屬年輕專案。
- S3 API：`http://localhost:9000`（健康檢查 `/health`）；網頁管理介面：`http://localhost:9001/rustfs/console/`（根路徑 `/` 回 403 是正常的）。
- 帳密：`.env` 的 `RUSTFS_ACCESS_KEY`／`RUSTFS_SECRET_KEY`。客戶端須用**路徑式定址**（path-style）。
- 容器以非 root（UID 10001）執行，資料用具名 volume `rustfsdata`；改用 bind mount 時目錄必須可被 10001 寫入，否則啟動失敗。
- 2026-11-06 已用 S3 客戶端實測：建 bucket、上傳、下載、列表、刪除（含中文物件鍵）皆正常。
- **不使用 MinIO**：官方社群版 2026-02 已封存、映像停發、不再有安全修補。正式環境可改接 AWS S3、Cloudflare R2、SeaweedFS，程式不變、只改設定。

### MinerU（暫不串接）

- 需要 NVIDIA GPU（vLLM VLM 後端），本機只有 Intel Arc 內顯，無法執行。
- 目前只維護 adapter 與單元測試（見 [../adapters/CLAUDE.md](../adapters/CLAUDE.md)）；compose 區塊保留註解，附有 GPU 主機的建置指令。

## 注意

- C:、D: 剩餘空間各約 20 GB（2026-11-06），拉新映像前先確認空間。
- 容器操作前先 `docker ps` 確認沒有埠衝突。
