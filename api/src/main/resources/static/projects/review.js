/*
 * 待審表格清單：GET /api/v1/projects/{id}/table-review（依品質分數由高到低），點「開啟」到檢視器修正該文件的表格。
 */
(() => {
  'use strict';

  const $ = (id) => document.getElementById(id);
  const projectId = new URLSearchParams(location.search).get('project');

  function el(tag, cls, text) {
    const e = document.createElement(tag);
    if (cls) e.className = cls;
    if (text != null) e.textContent = text;
    return e;
  }

  /** 分數顏色：≥ 40 紅、≥ 20 橙、其餘灰。 */
  function level(score) {
    return score >= 40 ? 'high' : score >= 20 ? 'mid' : 'low';
  }

  async function load() {
    $('status').textContent = '載入中…';
    const all = $('showAll').checked;
    const res = await fetch(`/api/v1/projects/${encodeURIComponent(projectId)}/table-review?all=${all}`);
    if (!res.ok) {
      $('status').textContent = `載入失敗：HTTP ${res.status}`;
      return;
    }
    const rows = await res.json();
    $('summary').textContent = `共 ${rows.length} 張；分數 ≥ 40 的 ${rows.filter((r) => r.score >= 40).length} 張`;
    $('rows').replaceChildren(...rows.map((r) => {
      const t = r.table;
      const tr = el('tr');
      tr.append(el('td', `score ${level(r.score)}`, String(r.score)), el('td', null, t.sourceName),
        el('td', null, String(t.pageNo)), el('td', null, t.title || '（無表名）'),
        el('td', 'reasons', r.reasons.join('、') || '—'));
      const open = el('a', null, '開啟');
      open.href = `../viewer/index.html?doc=${encodeURIComponent(t.documentId)}`;
      open.target = '_blank';
      const td = el('td');
      td.append(open);
      tr.append(td);
      return tr;
    }));
    $('status').textContent = '';
  }

  async function init() {
    if (!projectId) {
      $('status').textContent = '網址缺少 project 參數';
      return;
    }
    const p = await fetch(`/api/v1/projects/${encodeURIComponent(projectId)}`).then((r) => r.ok ? r.json() : null)
      .catch(() => null);
    $('projectTitle').textContent = p ? `${p.name}　待審表格` : '待審表格';
    $('showAll').addEventListener('change', load);
    load();
  }

  init();
})();
