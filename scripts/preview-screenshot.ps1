<#
.SYNOPSIS
  對解析結果預覽頁截圖（Playwright），用來人工核對抽取品質與版面。

.DESCRIPTION
  前置條件：應用執行中（mvn -pl api spring-boot:run，預設 http://localhost:8090），且文件已解析完成。
  documentId 可從 scripts/m2a-smoke.ps1 的輸出或 GET /api/v1/tasks/{id} 的 documentId 取得。
  需要 Playwright 的 Chromium（首次執行：npx playwright install chromium）。

.EXAMPLE
  ./scripts/preview-screenshot.ps1 -DocumentId 4f0c...-... -OutFile logs/preview.png
#>
param(
    # 解析結果 id
    [Parameter(Mandatory = $true)][string]$DocumentId,
    # 應用位址
    [string]$BaseUrl = 'http://localhost:8090',
    # 截圖輸出位置
    [string]$OutFile = 'logs/preview.png',
    # 截整頁（含捲動部分）
    [switch]$FullPage = $true
)

$ErrorActionPreference = 'Stop'
$url = "$BaseUrl/api/v1/documents/$DocumentId/preview"

# 先確認頁面可取得，避免截到錯誤頁
$status = (Invoke-WebRequest -Uri $url -Method Head -SkipHttpErrorCheck).StatusCode
if ($status -ne 200) { throw "預覽頁回應 $status：$url" }

New-Item -ItemType Directory -Force (Split-Path $OutFile) | Out-Null
$args = @('playwright', 'screenshot', '--viewport-size=1280,900', '--wait-for-timeout=1000')
if ($FullPage) { $args += '--full-page' }
$args += @($url, $OutFile)
npx @args
if ($LASTEXITCODE -ne 0) { throw "Playwright 截圖失敗（exit $LASTEXITCODE）" }
Write-Host "已截圖：$OutFile"
