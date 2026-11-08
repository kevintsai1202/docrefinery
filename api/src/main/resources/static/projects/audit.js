/*
 * 稽核頁：GET /api/v1/projects/{id}/audit?status=（發現列表）、GET …/audit/cross-table（跨表差異）、
 * POST …/audit/run（立即重跑）、POST /api/v1/audit/{findingId}/review（人工覆核）。
 */
(() => {
  'use strict';

  const $ = (id) => document.getElementById(id);
  const projectId = new URLSearchParams(location.search).get('project');
  /** 原因代碼的中文。 */
  const CAUSES = {
    ROUNDING: '四捨五入', SOURCE_AS_IS: '原表如此', NOT_A_SUM: '不是加總', PARSE_ERROR: '解析錯誤',
    INCOMPLETE: '細項不全：需跨頁合併或補擷取',
  };
  /** 狀態的中文。 */
  const STATUSES = {
    OPEN: '待覆核', CONFIRMED: '已確認錯誤', AUTO_CLEARED: '自動排除', DISMISSED: '人工排除',
  };

  function el(tag, cls, text) {
    const e = document.createElement(tag);
    if (cls) e.className = cls;
    if (text != null) e.textContent = text;
    return e;
  }

  /** 一筆發現的列：合計、細項加總、差距、細項明細（展開）、原因、覆核按鈕。 */
  function row(f) {
    const d = JSON.parse(f.detail);
    const tr = el('tr');
    const doc = el('td');
    const link = el('a', null, f.sourceName);
    link.href = `../viewer/index.html?doc=${encodeURIComponent(f.documentId)}`;
    link.target = '_blank';
    doc.append(link);
    const title = el('td');
    title.append(el('div', null, f.title || '（無表名）'));
    const det = el('details', 'parts');
    det.append(el('summary', null, `${d.totalLabel}（${f.axis === 'ROW' ? '往下加' : '往右加'}，${d.parts.length} 項）`));
    const ul = el('ul');
    d.parts.forEach((p) => ul.append(el('li', null, `${p.label}：${p.value}`)));
    det.append(ul);
    title.append(det);
    const cause = el('td', `cause ${f.cause || ''}`,
      !f.cause ? '未判斷' : f.cause === 'INCOMPLETE' ? CAUSES.INCOMPLETE
        : `${CAUSES[f.cause] || f.cause}（${Math.round((f.confidence || 0) * 100)}%）`);
    const act = el('td', 'actions');
    act.append(el('div', 'muted', STATUSES[f.status] || f.status));
    [['CONFIRMED', '確認錯誤'], ['DISMISSED', '排除'], ['OPEN', '改回待覆核']]
      .filter(([s]) => s !== f.status)
      .forEach(([s, label]) => {
        const b = el('button', null, label);
        b.type = 'button';
        b.addEventListener('click', () => review(f.id, s));
        act.append(b);
      });
    tr.append(doc, el('td', 'num', String(f.pageNo)), title, el('td', 'num', String(d.total)),
      el('td', 'num', String(d.sum)), el('td', 'num diff', String(d.diff)), cause, act);
    return tr;
  }

  /** 人工覆核：改狀態後重新載入。 */
  async function review(id, status) {
    const res = await fetch(`/api/v1/audit/${encodeURIComponent(id)}/review`, {
      method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ status }),
    });
    $('status').textContent = res.ok ? '已更新' : `更新失敗：HTTP ${res.status}`;
    if (res.ok) load();
  }

  async function load() {
    $('status').textContent = '載入中…';
    const st = $('statusFilter').value;
    const res = await fetch(`/api/v1/projects/${encodeURIComponent(projectId)}/audit?status=${encodeURIComponent(st)}`);
    if (!res.ok) {
      $('status').textContent = `載入失敗：HTTP ${res.status}`;
      return;
    }
    const data = await res.json();
    const counts = Object.entries(data.counts).map(([k, v]) => `${STATUSES[k] || k} ${v}`).join('、');
    const ran = data.run && data.run.ran_at
      ? `上次稽核 ${new Date(data.run.ran_at).toLocaleString()}，${data.run.tables} 張表；` : '尚未稽核；';
    $('summary').textContent = `${ran}${counts || '沒有發現'}`;
    $('rows').replaceChildren(...data.findings.map(row));
    $('status').textContent = '';
  }

  /** 跨表數值差異（參考用）。 */
  async function loadCross() {
    const res = await fetch(`/api/v1/projects/${encodeURIComponent(projectId)}/audit/cross-table`);
    if (!res.ok) return;
    const rows = await res.json();
    if (!rows.length) {
      const tr = el('tr');
      const td = el('td', 'muted', '沒有');
      td.colSpan = 5;
      tr.append(td);
      $('cross').replaceChildren(tr);
      return;
    }
    $('cross').replaceChildren(...rows.map((r) => {
      const tr = el('tr');
      tr.append(el('td', null, r.indicator), el('td', null, r.period), el('td', null, r.dimensions),
        el('td', null, `${r.values}${r.std_unit ? ' ' + r.std_unit : ''}`), el('td', 'num', String(r.documents)));
      return tr;
    }));
  }

  /** 立即重跑稽核。 */
  async function run() {
    $('run').disabled = true;
    $('status').textContent = '稽核中…（判斷原因需要一點時間）';
    const res = await fetch(`/api/v1/projects/${encodeURIComponent(projectId)}/audit/run`, { method: 'POST' });
    $('run').disabled = false;
    if (!res.ok) {
      $('status').textContent = `稽核失敗：HTTP ${res.status}`;
      return;
    }
    const r = await res.json();
    $('status').textContent = `完成：${r.tables} 張表、${r.findings} 筆發現、新判斷 ${r.judged} 筆`;
    load();
  }

  async function init() {
    if (!projectId) {
      $('status').textContent = '網址缺少 project 參數';
      return;
    }
    const p = await fetch(`/api/v1/projects/${encodeURIComponent(projectId)}`).then((r) => r.ok ? r.json() : null)
      .catch(() => null);
    $('projectTitle').textContent = p ? `${p.name}　稽核` : '稽核';
    $('statusFilter').addEventListener('change', load);
    $('run').addEventListener('click', run);
    load();
    loadCross();
  }

  init();
})();
