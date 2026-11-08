/*
 * 處理進度頁：GET /api/v1/projects/{id}/documents 取文件清單，逐一 GET /api/v1/documents/{doc}/timeline 每 3 秒更新；
 * 點文件後以 EventSource 連 /api/v1/documents/{doc}/events 即時顯示詳細時間軸。
 */
(() => {
  'use strict';

  const $ = (id) => document.getElementById(id);
  const projectId = new URLSearchParams(location.search).get('project');
  /** 階段順序（與後端一致）。 */
  const STAGES = ['upload', 'parse', 'index', 'digest', 'classify', 'summary', 'table', 'align'];
  /** 狀態中文。 */
  const STATUS = { WAITING: '未輪到', QUEUED: '排隊', RUNNING: '執行中', DONE: '完成', FAILED: '失敗', SKIPPED: '略過' };
  let source = null;

  async function getJson(path) {
    const res = await fetch(path);
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    return res.json();
  }

  /** 成果數量的簡短文字。 */
  function countsText(s) {
    const c = s.counts || {};
    switch (s.stage) {
      case 'parse': return c.totalPages ? `${c.pagesDone}/${c.totalPages} 頁` : '';
      case 'index': return c.chunks ? `${c.chunks} 塊` : '';
      case 'digest': return c.sections ? `${c.sections} 節${c.review ? `，待審 ${c.review}` : ''}` : '';
      case 'classify': return c.chunks ? `${c.chunks} 塊，待審 ${c.review}` : '';
      case 'summary': return c.summaries ? `${c.summaries} 則` : '';
      case 'table': return c.tables ? `${c.tables} 表 ${c.facts} 格，未過 ${c.invalid}` : '';
      case 'align': return c.categorized ? `${c.categorized} 表歸類，${c.factsWithDimensions} 格有維度${c.summaries ? `，${c.summaries} 表有摘要` : ''}` : '';
      default: return '';
    }
  }

  function chip(s) {
    const span = document.createElement('span');
    span.className = `chip s-${s.status}`;
    span.textContent = STATUS[s.status] || s.status;
    const t = countsText(s);
    if (t) {
      const small = document.createElement('small');
      small.textContent = t;
      span.append(small);
    }
    if (s.error) span.title = s.error;
    return span;
  }

  async function refresh() {
    try {
      const docs = await getJson(`/api/v1/projects/${encodeURIComponent(projectId)}/documents`);
      const rows = await Promise.all(docs.map(async (d) => {
        const id = d.documentId || d.id;
        const stages = await getJson(`/api/v1/documents/${encodeURIComponent(id)}/timeline`).catch(() => []);
        const tr = document.createElement('tr');
        const name = document.createElement('td');
        const a = document.createElement('a');
        a.className = 'doc';
        a.textContent = d.sourceName || id;
        a.addEventListener('click', () => watch(id, a.textContent));
        name.append(a);
        tr.append(name);
        for (const code of STAGES) {
          const td = document.createElement('td');
          const s = stages.find((x) => x.stage === code);
          if (s) td.append(chip(s));
          tr.append(td);
        }
        return tr;
      }));
      $('rows').replaceChildren(...rows);
      $('status').textContent = `${docs.length} 份文件，更新於 ${new Date().toLocaleTimeString()}`;
    } catch (e) {
      $('status').textContent = `更新失敗：${e.message}`;
    }
  }

  /** 詳細時間軸：SSE 即時推送。 */
  function watch(id, name) {
    if (source) source.close();
    $('detail').hidden = false;
    $('detailTitle').textContent = `${name}　詳細時間軸（即時）`;
    source = new EventSource(`/api/v1/documents/${encodeURIComponent(id)}/events`);
    source.addEventListener('timeline', (e) => {
      const stages = JSON.parse(e.data);
      $('detailStages').replaceChildren(...stages.map((s) => {
        const li = document.createElement('li');
        li.append(`${s.label}　`, chip(s));
        if (s.startedAt) li.append(`　${new Date(s.startedAt).toLocaleString()}`);
        if (s.error) {
          const err = document.createElement('div');
          err.className = 'err';
          err.textContent = s.error;
          li.append(err);
        }
        return li;
      }));
    });
    source.addEventListener('done', () => source.close());
  }

  /** 批次任務：SSE 推送專案的批次清單。 */
  let batchList = [];
  let openBatch = null;

  /** 秒數轉成「約 N 分 M 秒」。 */
  function fmtSec(sec) {
    if (sec == null) return '—';
    const m = Math.floor(sec / 60);
    const s = Math.round(sec % 60);
    return m ? `${m} 分 ${s} 秒` : `${s} 秒`;
  }

  /** 成本：各供應商呼叫數與 token。 */
  function fmtCost(cost) {
    if (!cost || !cost.length) return 'AI 呼叫 0 次';
    return cost.map((c) => `${c.provider} ${c.calls} 次（輸入 ${c.promptTokens}、輸出 ${c.completionTokens}`
      + `${c.cachedTokens ? `、快取 ${c.cachedTokens}` : ''} token）`).join('；');
  }

  function renderBatches() {
    if (!batchList.length) {
      $('batches').replaceChildren(Object.assign(document.createElement('p'), { className: 'muted', textContent: '沒有批次任務' }));
      return;
    }
    $('batches').replaceChildren(...batchList.map((v) => {
      const b = v.batch;
      const div = document.createElement('div');
      div.className = 'batch';
      div.dataset.id = b.id;
      const head = document.createElement('div');
      const state = b.finishedAt ? '已結束' : '進行中';
      head.textContent = `${b.label}　${state}　完成 ${v.done}／${v.total}${v.failed ? `，失敗 ${v.failed}` : ''}`
        + `${v.running ? `，處理中 ${v.running}` : ''}${b.skipped ? `，略過 ${b.skipped}（建立時正在處理）` : ''}`;
      const bar = document.createElement('div');
      bar.className = 'bar';
      for (const [k, n] of [['DONE', v.done], ['FAILED', v.failed], ['RUNNING', v.running]]) {
        if (!n) continue;
        const span = document.createElement('span');
        span.className = `b-${k}`;
        span.style.width = `${(100 * n) / Math.max(1, v.total)}%`;
        bar.append(span);
      }
      const meta = document.createElement('div');
      meta.className = 'meta';
      meta.textContent = `開始 ${new Date(b.createdAt).toLocaleString()}${b.createdBy ? `（${b.createdBy}）` : ''}　`
        + `平均每份 ${fmtSec(v.secondsPerDoc)}　預估剩餘 ${b.finishedAt ? '—' : fmtSec(v.etaSeconds)}　`
        + `同時處理 ${v.concurrency} 份　${fmtCost(v.cost)}`;
      div.append(head, bar, meta);
      div.addEventListener('click', () => { openBatch = b.id; renderDetail(); });
      return div;
    }));
    renderDetail();
  }

  /** 批次明細：每份文件的狀態、成果與錯誤。 */
  function renderDetail() {
    const v = batchList.find((x) => x.batch.id === openBatch);
    if (!v) { $('batchDetail').hidden = true; return; }
    const digest = v.batch.stage === 'digest';
    const table = document.createElement('table');
    const head = digest ? ['文件', '狀態', '章節', '重寫', '待審', '錯誤'] : ['文件', '狀態', '有維度的事實', '錯誤'];
    table.innerHTML = `<thead><tr>${head.map((h) => `<th>${h}</th>`).join('')}</tr></thead>`;
    const body = document.createElement('tbody');
    for (const it of v.items) {
      const tr = document.createElement('tr');
      const cells = digest
        ? [it.sourceName, null, it.counts.sections, it.counts.rewritten, it.counts.review, it.error || '']
        : [it.sourceName, null, it.counts.factsWithDimensions, it.error || ''];
      cells.forEach((c, i) => {
        const td = document.createElement('td');
        if (i === 1) td.append(chip({ status: it.status, counts: {} }));
        else td.textContent = c == null ? '' : String(c);
        tr.append(td);
      });
      body.append(tr);
    }
    table.append(body);
    const title = document.createElement('h4');
    title.textContent = `${v.batch.label}　明細`;
    $('batchDetail').replaceChildren(title, table);
    $('batchDetail').hidden = false;
  }

  function watchBatches() {
    const es = new EventSource(`/api/v1/projects/${encodeURIComponent(projectId)}/batches/events`);
    es.addEventListener('batches', (e) => { batchList = JSON.parse(e.data); renderBatches(); });
  }

  /** 建立「重新摘要含待審的文件」批次。 */
  async function redigestReview() {
    const res = await fetch(`/api/v1/projects/${encodeURIComponent(projectId)}/batches`, {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ kind: 'REDIGEST', onlyNeedsReview: true }),
    });
    if (!res.ok) { $('status').textContent = `建立失敗：HTTP ${res.status}`; return; }
    const r = await res.json();
    $('status').textContent = `已排入 ${r.documents} 份，略過 ${r.skipped} 份（正在處理）。${r.note || ''}`;
  }

  async function init() {
    if (!projectId) {
      $('status').textContent = '網址缺少 project 參數';
      return;
    }
    const p = await getJson(`/api/v1/projects/${encodeURIComponent(projectId)}`).catch(() => null);
    $('projectTitle').textContent = p ? `${p.name}　處理進度` : '處理進度';
    $('redigestReview').addEventListener('click', redigestReview);
    watchBatches();
    await refresh();
    setInterval(refresh, 3000);
  }

  init();
})();
