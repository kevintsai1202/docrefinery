<#
.SYNOPSIS
  全流程煙霧測試（真實服務）：建專案與議題 → 上傳樣本 → 解析 → 建索引（Voyage）→ 議題歸類（Jev）→
  報告×議題摘要（LLM＋Jev 支持檢查）→ 多層檢索。

.DESCRIPTION
  前置條件：
    - docker compose 服務（PostgreSQL、RustFS、docling-serve）執行中。
    - 應用以正常設定執行中（worker 開啟、.env 有 API_KEY、VOYAGE_API_KEY 與 TYPESAFE_API_KEY）：
        mvn -pl api spring-boot:run
  會產生雲端呼叫費用（Voyage 向量化、Jev 歸類／支持檢查／重排、LLM 摘要）。
  結果（各文件歸類、摘要、待審清單、檢索結果）寫到 -OutFile 的 JSON，主控台印重點。

.EXAMPLE
  ./scripts/pipeline-smoke.ps1 2>&1 | Tee-Object -FilePath logs/pipeline-smoke.log
#>
param(
    [string]$BaseUrl = 'http://localhost:8090',
    [string[]]$Files = @('samples/raw/p16-17.pdf', 'samples/raw/scan-p16.pdf', 'samples/raw/US07948369-p1-2.pdf'),
    [string[]]$Queries = @('非典型工作者人數', '失業者找尋工作的原因', '部分時間工作', '專利申請範圍'),
    # 第一個查詢加上議題篩選，驗證「專案＋議題」層
    [string]$TopicForFirstQuery = '就業與勞動',
    [int]$TimeoutSeconds = 900,
    [string]$OutFile = 'logs/pipeline-smoke.json'
)

$ErrorActionPreference = 'Stop'

# 1. 建專案（政府統計領域），議題用領域設定的預設議題（不呼叫 LLM 建議，結果才可重現）
$domain = (Invoke-RestMethod "$BaseUrl/api/v1/domains") | Where-Object id -eq 'gov-statistics'
$name = "煙霧測試 $(Get-Date -Format 'yyyyMMdd-HHmmss')"
$project = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/v1/projects" -ContentType 'application/json' `
    -Body (@{ name = $name; domain = 'gov-statistics' } | ConvertTo-Json)
$topics = @($domain.seedTopics | ForEach-Object { @{ name = $_.name; description = $_.description; source = 'AI' } })
Invoke-RestMethod -Method Put -Uri "$BaseUrl/api/v1/projects/$($project.id)/topics" -ContentType 'application/json; charset=utf-8' `
    -Body ([System.Text.Encoding]::UTF8.GetBytes((ConvertTo-Json -InputObject $topics -Depth 4))) | Out-Null
Write-Host "專案 $name（$($project.id)），議題 $($topics.Count) 個"

# 2. 上傳
$docs = @()
foreach ($f in $Files) {
    $r = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/v1/documents" -Form @{ file = Get-Item $f; projectId = $project.id }
    Write-Host ("上傳 {0} → 文件 {1}，任務 {2}" -f (Split-Path $f -Leaf), $r.documentId, $r.task.status)
    $docs += [pscustomobject]@{ file = (Split-Path $f -Leaf); id = $r.documentId }
}

# 3. 等每份文件歸類完成（解析 → 建索引 → 歸類，皆由背景 worker 處理）
$deadline = (Get-Date).AddSeconds($TimeoutSeconds)
$results = @{}
foreach ($d in $docs) {
    do {
        if ((Get-Date) -gt $deadline) { throw "等待逾時：$($d.file)" }
        Start-Sleep -Seconds 5
        $t = Invoke-RestMethod "$BaseUrl/api/v1/documents/$($d.id)/topics"
    } while ($t.status -notin @('CLASSIFIED', 'FAILED'))
    if ($t.status -eq 'FAILED') { throw "歸類失敗：$($d.file)" }
    $results[$d.file] = $t
    $summary = ($t.counts.PSObject.Properties | ForEach-Object { "$($_.Name)×$($_.Value)" }) -join '、'
    Write-Host "歸類完成 $($d.file)：$summary"
    foreach ($c in $t.chunks) {
        $head = ($c.content -replace '\s+', ' ')
        Write-Host ("  切塊 {0} p{1} [{2}] → {3} 信心 {4:N3}{5}｜{6}" -f $c.ordinal, $c.pageFrom, $c.kind, $c.topic,
            $c.confidence, $(if ($c.needsReview) { ' 待審' } else { '' }), $head.Substring(0, [Math]::Min(30, $head.Length)))
    }
}

# 4. 報告×議題摘要（歸類完成後由背景 worker 產生；待審切塊預設不納入）
$summaries = @{}
foreach ($d in $docs) {
    do {
        if ((Get-Date) -gt $deadline) { throw "等待摘要逾時：$($d.file)" }
        Start-Sleep -Seconds 5
        $s = Invoke-RestMethod "$BaseUrl/api/v1/documents/$($d.id)/summaries"
    } while ($s.status -notin @('SUMMARIZED', 'FAILED'))
    if ($s.status -eq 'FAILED') { throw "摘要失敗：$($d.file)" }
    $summaries[$d.file] = $s
    Write-Host "摘要完成 $($d.file)：$(@($s.summaries).Count) 個議題"
    foreach ($t in $s.summaries) {
        Write-Host "  【$($t.topic)】（未納入待審 $($t.excludedPendingReview) 筆）"
        foreach ($p in $t.points) {
            $pages = (@($p.sources) | ForEach-Object { $_.pageFrom } | Select-Object -Unique) -join ','
            Write-Host ("    ・{0}（頁 {1}，支持 {2}{3}）" -f $p.text, $pages,
                $(if ($null -ne $p.support) { '{0:N2}' -f $p.support } else { '-' }),
                $(if ($p.needsReview) { '，待審' } else { '' }))
        }
    }
}

# 5. 待審清單
$review = Invoke-RestMethod "$BaseUrl/api/v1/projects/$($project.id)/review"
Write-Host "待審 $(@($review).Count) 筆"

# 6. 多層檢索
$searches = @()
for ($i = 0; $i -lt $Queries.Count; $i++) {
    $q = $Queries[$i]
    $url = "$BaseUrl/api/v1/search?q=$([uri]::EscapeDataString($q))&projectId=$($project.id)&k=5"
    if ($i -eq 0 -and $TopicForFirstQuery) { $url += "&topics=$([uri]::EscapeDataString($TopicForFirstQuery))" }
    $hits = Invoke-RestMethod $url
    Write-Host "查詢「$q」$(if ($i -eq 0) { "（議題：$TopicForFirstQuery）" })："
    foreach ($h in $hits) {
        $head = ($h.content -replace '\s+', ' ')
        Write-Host ("  [{0}] {1} p{2} 向量 {3} 相關 {4}{5}｜{6}" -f $h.tier, $h.sourceName, $h.pageFrom,
            $(if ($null -ne $h.vectorScore) { '{0:N3}' -f $h.vectorScore } else { '-' }),
            $(if ($null -ne $h.relevance) { '{0:N2}' -f $h.relevance } else { '-' }),
            $(if ($h.otherProject) { ' 其他專案' } else { '' }), $head.Substring(0, [Math]::Min(30, $head.Length)))
    }
    $searches += [pscustomobject]@{ query = $q; hits = $hits }
}

New-Item -ItemType Directory -Force (Split-Path $OutFile) | Out-Null
[pscustomobject]@{ project = $project; documents = $results; summaries = $summaries; review = $review; searches = $searches } |
    ConvertTo-Json -Depth 8 | Set-Content -Encoding utf8 $OutFile
Write-Host "完成，結果寫入 $OutFile"
