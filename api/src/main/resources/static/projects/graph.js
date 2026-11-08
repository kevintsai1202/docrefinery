/*
 * 圖譜頁：GET /api/v1/projects/{id}/graph 畫節點與邊（Cytoscape.js）；點節點 GET /api/v1/graph/nodes/{id} 看內容與鄰居；
 * 地區／指標／年度節點可勾選，「查數值」POST /api/v1/projects/{id}/graph/facts 列出表格事實。
 */
(() => {
  'use strict';

  const $ = (id) => document.getElementById(id);
  const projectId = new URLSearchParams(location.search).get('project');
  /** 節點種類：顯示名稱、顏色、預設是否顯示。 */
  const KINDS = {
    DOCUMENT: ['文件', '#2563eb', true], CATEGORY: ['表格種類', '#7c3aed', true], TOPIC: ['議題', '#db2777', true],
    INDICATOR: ['指標', '#059669', true], REGION: ['地區', '#d97706', true], PERIOD: ['年度', '#0891b2', true],
    TABLE: ['表格', '#6b7280', false],
  };
  /** 可勾選查數值的種類 → 選取欄位。 */
  const PICKABLE = { REGION: 'regions', INDICATOR: 'indicators', PERIOD: 'years' };
  const selection = { regions: new Set(), indicators: new Set(), years: new Set() };
  let cy = null;
  let current = null;
  /** 搜尋後加入圖中的節點 id（重新載入時仍保留）。 */
  const included = new Set();

  function el(tag, cls, text) {
    const e = document.createElement(tag);
    if (cls) e.className = cls;
    if (text != null) e.textContent = text;
    return e;
  }

  async function json(path, options) {
    const res = await fetch(path, options);
    if (!res.ok) throw new Error(`HTTP ${res.status}：${(await res.text()).slice(0, 200)}`);
    return res.json();
  }

  function kindsChosen() {
    return Object.keys(KINDS).filter((k) => $(`kind-${k}`).checked);
  }

  /** 載入並畫圖。 */
  async function load() {
    $('status').textContent = '載入圖譜…';
    const inc = [...included].map((id) => `&include=${encodeURIComponent(id)}`).join('');
    const g = await json(`/api/v1/projects/${encodeURIComponent(projectId)}/graph?kinds=${kindsChosen().join(',')}&limit=300${inc}`);
    $('buildInfo').textContent = g.build && g.build.builtAt
      ? `節點 ${g.build.nodes}、連線 ${g.build.edges}（建於 ${new Date(g.build.builtAt).toLocaleString()}）` : '尚未建圖';
    const elements = [
      ...g.nodes.map((n) => ({ data: { id: n.id, label: n.label.length > 18 ? n.label.slice(0, 18) + '…' : n.label,
        kind: n.kind, key: n.key, color: KINDS[n.kind][1] } })),
      ...g.edges.map((e) => ({ data: { id: `${e.src}-${e.dst}-${e.kind}`, source: e.src, target: e.dst, kind: e.kind } })),
    ];
    if (cy) cy.destroy();
    cy = cytoscape({
      container: $('cy'),
      elements,
      style: [
        { selector: 'node', style: { 'background-color': 'data(color)', label: 'data(label)', 'font-size': 10,
          color: '#374151', 'text-valign': 'bottom', 'text-margin-y': 4, width: 18, height: 18 } },
        { selector: 'node.picked', style: { 'border-width': 4, 'border-color': '#111827' } },
        { selector: 'node:selected', style: { 'border-width': 3, 'border-color': '#ef4444' } },
        { selector: 'edge', style: { width: 1, 'line-color': '#d1d5db', 'curve-style': 'haystack' } },
      ],
      layout: { name: 'cose', animate: false, nodeRepulsion: 9000, idealEdgeLength: 90 },
    });
    cy.on('tap', 'node', (evt) => showNode(evt.target.id()));
    markPicked();
    $('status').textContent = `顯示 ${g.nodes.length} 個節點、${g.edges.length} 條連線`;
  }

  /** 節點明細：內容與鄰居。 */
  async function showNode(id) {
    const d = await json(`/api/v1/graph/nodes/${encodeURIComponent(id)}`);
    current = d.node;
    $('nodeTitle').textContent = d.node.label;
    $('nodeMeta').textContent = `${KINDS[d.node.kind][0]}　${Object.entries(d.node.props || {})
      .filter(([k]) => !/Id$/.test(k)).map(([k, v]) => `${k}：${v}`).join('　')}`;
    const field = PICKABLE[d.node.kind];
    $('pickWrap').hidden = !field;
    if (field) $('pick').checked = selection[field].has(d.node.key);
    const c = $('nodeContent');
    c.replaceChildren();
    if (d.content.digest) c.append(el('div', null, d.content.digest));
    if (d.content.summary) {
      const s = JSON.parse(d.content.summary);
      c.append(el('div', null, (s.highlights || []).join('\n') || '（沒有表格重點）'));
    }
    if (d.content.facts) c.append(factTable(d.content.facts.slice(0, 80)));
    $('neighbors').replaceChildren(...d.neighbors.map((n) => {
      const li = el('li');
      const a = el('a', null, `${KINDS[n.node.kind][0]}：${n.node.label}`);
      a.addEventListener('click', () => { cy.$id(n.node.id).select(); showNode(n.node.id); });
      li.append(a, ` ${n.edgeKind}${n.weight > 1 ? '（' + n.weight + '）' : ''}`);
      return li;
    }));
  }

  /** 事實小表（節點內容與查數值共用）。 */
  function factTable(rows) {
    const t = el('table');
    rows.forEach((r) => {
      const tr = el('tr');
      [r.period || '—', r.region || '全國', r.label, `${r.value}${r.unit ? ' ' + r.unit : ''}`].forEach((v) => tr.append(el('td', null, v)));
      t.append(tr);
    });
    return t;
  }

  function markPicked() {
    if (!cy) return;
    cy.nodes().removeClass('picked');
    cy.nodes().forEach((n) => {
      const field = PICKABLE[n.data('kind')];
      const key = n.data('key');
      if (field && key && selection[field].has(key)) n.addClass('picked');
    });
    const parts = [['地區', 'regions'], ['指標', 'indicators'], ['年度', 'years']]
      .filter(([, f]) => selection[f].size).map(([l, f]) => `${l}：${[...selection[f]].join('、')}`);
    $('selectionText').textContent = parts.length ? parts.join('　') : '（尚未選取）';
  }

  function togglePick() {
    const field = PICKABLE[current.kind];
    if (!field) return;
    if ($('pick').checked) selection[field].add(current.key); else selection[field].delete(current.key);
    markPicked();
  }

  async function queryFacts() {
    $('status').textContent = '查數值…';
    try {
      const rows = await json(`/api/v1/projects/${encodeURIComponent(projectId)}/graph/facts`, {
        method: 'POST', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ regions: [...selection.regions], indicators: [...selection.indicators],
          years: [...selection.years] }),
      });
      $('factRows').replaceChildren(...rows.map((r) => {
        const tr = el('tr');
        [r.period || '—', r.region || '全國', r.indicator || '—', r.label, `${r.value}${r.unit ? ' ' + r.unit : ''}`,
          `${r.sourceName} 第 ${r.pageNo} 頁`].forEach((v) => tr.append(el('td', null, v)));
        return tr;
      }));
      $('status').textContent = `${rows.length} 筆`;
    } catch (e) {
      $('status').textContent = `查詢失敗：${e.message}`;
    }
  }

  /** 搜尋節點：列出結果，點選後加入圖中並顯示內容。 */
  async function search() {
    const q = $('searchBox').value.trim();
    if (!q) return;
    const rows = await json(`/api/v1/projects/${encodeURIComponent(projectId)}/graph/search?q=${encodeURIComponent(q)}`);
    $('searchResults').replaceChildren(...rows.map((n) => {
      const li = el('li');
      const a = el('a', null, `${KINDS[n.kind][0]}：${n.label.length > 40 ? n.label.slice(0, 40) + '…' : n.label}`);
      a.addEventListener('click', async () => {
        if (!cy.$id(n.id).length) {
          included.add(n.id);
          await load();
        }
        cy.$id(n.id).select();
        showNode(n.id);
      });
      li.append(a);
      return li;
    }));
    if (!rows.length) $('searchResults').replaceChildren(el('li', 'muted', '找不到'));
  }

  async function init() {
    if (!projectId) {
      $('status').textContent = '網址缺少 project 參數';
      return;
    }
    const p = await json(`/api/v1/projects/${encodeURIComponent(projectId)}`).catch(() => null);
    $('projectTitle').textContent = p ? `${p.name}　圖譜` : '圖譜';
    $('kinds').replaceChildren(...Object.entries(KINDS).map(([k, [label, color, on]]) => {
      const l = el('label');
      const cb = el('input');
      cb.type = 'checkbox';
      cb.id = `kind-${k}`;
      cb.checked = on;
      cb.addEventListener('change', load);
      const dot = el('span', 'dot');
      dot.style.backgroundColor = color;
      l.append(cb, dot, label);
      return l;
    }));
    $('pick').addEventListener('change', togglePick);
    $('searchBtn').addEventListener('click', search);
    $('searchBox').addEventListener('keydown', (e) => { if (e.key === 'Enter') search(); });
    $('factsBtn').addEventListener('click', queryFacts);
    $('clearBtn').addEventListener('click', () => {
      Object.values(selection).forEach((s) => s.clear());
      $('pick').checked = false;
      markPicked();
    });
    $('rebuildBtn').addEventListener('click', async () => {
      $('status').textContent = '重建中…';
      await json(`/api/v1/projects/${encodeURIComponent(projectId)}/graph/rebuild`, { method: 'POST' });
      load();
    });
    load();
  }

  init();
})();
