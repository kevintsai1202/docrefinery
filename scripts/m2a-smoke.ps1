<#
.SYNOPSIS
  M2a 煙霧測試：上傳一份文件到執行中的 Docrefinery，輪詢任務直到完成，並取回 UnifiedDoc。

.DESCRIPTION
  前置條件（於專案根目錄）：
    docker compose -f deploy/docker-compose.yml up -d     # docling-serve、postgres、rustfs
    mvn -pl api -am clean install -DskipTests
    mvn -pl api spring-boot:run                           # 另開視窗，預設 http://localhost:8090

  CPU 版 docling-serve 每頁約 25～74 秒，請用頁數少的檔案（例如 2～5 頁）。

.EXAMPLE
  ./scripts/m2a-smoke.ps1 -PdfPath samples/raw/p16-17.pdf
#>
param(
    # 要上傳的檔案
    [Parameter(Mandatory = $true)][string]$PdfPath,
    # 應用位址
    [string]$BaseUrl = 'http://localhost:8090',
    # 最長等待秒數
    [int]$TimeoutSeconds = 900,
    # 解析結果輸出位置
    [string]$OutFile = 'logs/m2a-smoke.unified.json'
)

$ErrorActionPreference = 'Stop'

# 1. 上傳
$uploaded = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/v1/documents" -Form @{ file = Get-Item $PdfPath }
# 上傳當下就有文件 id；解析進度看任務
$documentId = $uploaded.documentId
$task = $uploaded.task
Write-Host "文件 $documentId 任務 $($task.id) 狀態 $($task.status)"

# 2. 輪詢直到 PARSED 或 FAILED
$deadline = (Get-Date).AddSeconds($TimeoutSeconds)
while ($task.status -notin @('PARSED', 'FAILED')) {
    if ((Get-Date) -gt $deadline) { throw "等待逾時（$TimeoutSeconds 秒），最後狀態 $($task.status)" }
    Start-Sleep -Seconds 5
    $task = Invoke-RestMethod -Uri "$BaseUrl/api/v1/tasks/$($task.id)"
    Write-Host ("狀態 {0}  進度 {1}/{2}  嘗試 {3}" -f $task.status, $task.pagesDone, $task.totalPages, $task.attempts)
}
if ($task.status -eq 'FAILED') { throw "解析失敗：$($task.lastError)" }

# 3. 取回 UnifiedDoc
New-Item -ItemType Directory -Force (Split-Path $OutFile) | Out-Null
Invoke-WebRequest -Uri "$BaseUrl/api/v1/documents/$documentId/unified" -OutFile $OutFile
$doc = Get-Content $OutFile -Raw | ConvertFrom-Json
Write-Host "完成：$($doc.pages.Count) 頁，引擎 $($doc.engine.name) $($doc.engine.version)，輸出 $OutFile"
