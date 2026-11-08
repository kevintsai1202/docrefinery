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
      case 'digest': return c.sections ? `${c.sections} 節` : '';
      case 'classify': return c.chunks ? `${c.chunks} 塊，待審 ${c.review}` : '';
      case 'summary': return c.summaries ? `${c.summaries} 則` : '';
      case 'table': return c.tables ? `${c.tables} 表 ${c.facts} 格，未過 ${c.invalid}` : '';
      case 'align': return c.categorized ? `${c.categorized} 表歸類，${c.factsWithDimensions} 格有維度` : '';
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

  async function init() {
    if (!projectId) {
      $('status').textContent = '網址缺少 project 參數';
      return;
    }
    const p = await getJson(`/api/v1/projects/${encodeURIComponent(projectId)}`).catch(() => null);
    $('projectTitle').textContent = p ? `${p.name}　處理進度` : '處理進度';
    await refresh();
    setInterval(refresh, 3000);
  }

  init();
})();
