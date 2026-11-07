/*
 * 設定頁：依「套用範圍」（全域或某專案）顯示可調參數的生效值與來源，可儲存、重設；
 * 修改紀錄可還原；唯讀資訊顯示基礎設定與遮罩後的金鑰。文字一律 textContent，不插入 HTML。
 */
(() => {
  'use strict';

  const $ = (id) => document.getElementById(id);
  const SOURCE = { DEFAULT: '預設', GLOBAL: '全域', PROJECT: '專案' };
  const state = { projects: [], projectId: '' };

  async function api(method, path, body) {
    const res = await fetch(path, {
      method,
      headers: body === undefined ? {} : { 'Content-Type': 'application/json' },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    const text = await res.text();
    const data = text ? JSON.parse(text) : null;
    if (!res.ok) {
      throw new Error((data && (data.detail || data.message)) || `HTTP ${res.status}`);
    }
    return data;
  }

  function status(msg) {
    $('status').textContent = msg;
  }

  function actor() {
    return $('actor').value.trim();
  }

  function projectName(id) {
    if (!id) return '全域';
    const p = state.projects.find((x) => x.id === id);
    return p ? `專案「${p.name}」` : `專案 ${id}`;
  }

  async function load() {
    const q = state.projectId ? `?projectId=${encodeURIComponent(state.projectId)}` : '';
    const data = await api('GET', `/api/v1/settings${q}`);
    renderSettings(data.settings);
    renderReadOnly(data.readOnly);
    await loadHistory();
  }

  /** 依分組畫出設定表格。 */
  function renderSettings(settings) {
    const groups = new Map();
    for (const s of settings) {
      if (!groups.has(s.group)) groups.set(s.group, []);
      groups.get(s.group).push(s);
    }
    const sections = [];
    for (const [group, items] of groups) {
      const h = document.createElement('h3');
      h.textContent = group;
      const table = document.createElement('table');
      const head = document.createElement('tr');
      for (const t of ['參數', '值', '來源', '預設', '']) {
        const th = document.createElement('th');
        th.textContent = t;
        head.append(th);
      }
      table.append(head, ...items.map(row));
      sections.push(h, table);
    }
    $('groups').replaceChildren(...sections);
  }

  function row(s) {
    const tr = document.createElement('tr');
    tr.dataset.key = s.key;
    // 參數名稱與說明
    const name = document.createElement('td');
    const label = document.createElement('div');
    label.textContent = s.label;
    const desc = document.createElement('div');
    desc.className = 'desc';
    desc.textContent = [s.description, s.effect, rangeText(s)].filter(Boolean).join('；');
    const key = document.createElement('div');
    key.className = 'desc';
    key.textContent = s.key;
    name.append(label, desc, key);
    // 值
    const valueTd = document.createElement('td');
    valueTd.className = 'value';
    const input = editor(s);
    valueTd.append(input);
    // 來源與預設
    const src = document.createElement('td');
    const badge = document.createElement('span');
    badge.className = 'source';
    badge.textContent = SOURCE[s.source] || s.source;
    src.append(badge);
    const def = document.createElement('td');
    def.textContent = s.type === 'JSON' ? '內建規則（還原即回到內建）' : s.defaultValue;
    // 動作：專案範圍下，只能全域的設定不能改
    const actions = document.createElement('td');
    actions.className = 'actions';
    const locked = state.projectId && !s.projectOverridable;
    const save = button('儲存', async () => {
      await change('PUT', s, { value: valueOf(input, s), projectId: state.projectId || null, actor: actor() });
    });
    const reset = button('重設', async () => {
      const q = new URLSearchParams();
      if (state.projectId) q.set('projectId', state.projectId);
      if (actor()) q.set('actor', actor());
      await change('DELETE', s, undefined, `?${q}`);
    });
    save.disabled = locked;
    reset.disabled = locked;
    input.disabled = locked;
    if (locked) {
      save.title = '只能設定全域值';
    }
    actions.append(save, reset);
    tr.append(name, valueTd, src, def, actions);
    return tr;
  }

  function rangeText(s) {
    if (s.min != null && s.max != null) return `範圍 ${s.min}～${s.max}`;
    if (!s.projectOverridable) return '只能設定全域值';
    return '';
  }

  /** 依型別產生輸入元件。 */
  function editor(s) {
    if (s.type === 'BOOLEAN') {
      const cb = document.createElement('input');
      cb.type = 'checkbox';
      cb.checked = s.value === 'true';
      cb.setAttribute('aria-label', s.label);
      return cb;
    }
    if (s.type === 'ENUM') {
      const sel = document.createElement('select');
      sel.setAttribute('aria-label', s.label);
      for (const o of s.options) {
        const opt = document.createElement('option');
        opt.value = o;
        opt.textContent = o;
        opt.selected = o === s.value;
        sel.append(opt);
      }
      return sel;
    }
    if (s.type === 'JSON') {
      // 結構化設定（表格規則）：多行文字框，存檔時由伺服器驗證格式與正規表示式
      const ta = document.createElement('textarea');
      ta.className = 'json';
      ta.rows = 14;
      ta.spellcheck = false;
      ta.value = s.value;
      ta.setAttribute('aria-label', s.label);
      return ta;
    }
    const input = document.createElement('input');
    input.type = 'text';
    input.value = s.value;
    input.setAttribute('aria-label', s.label);
    return input;
  }

  function valueOf(input, s) {
    return s.type === 'BOOLEAN' ? String(input.checked) : input.value;
  }

  function button(text, onClick) {
    const b = document.createElement('button');
    b.type = 'button';
    b.className = 'btn';
    b.textContent = text;
    b.addEventListener('click', async () => {
      b.disabled = true;
      try {
        await onClick();
      } finally {
        b.disabled = false;
      }
    });
    return b;
  }

  async function change(method, s, body, query = '') {
    try {
      await api(method, `/api/v1/settings/${encodeURIComponent(s.key)}${query}`, body);
      await load();
      status(`${method === 'PUT' ? '已儲存' : '已重設'}：${s.label}（${projectName(state.projectId)}）`);
    } catch (e) {
      status(`${s.label}：${e.message}`);
    }
  }

  async function loadHistory() {
    const items = await api('GET', '/api/v1/settings/history?limit=50');
    $('history').replaceChildren(...items.map((a) => {
      const li = document.createElement('li');
      const text = document.createElement('span');
      const when = new Date(a.changedAt).toLocaleString();
      text.textContent = `${when}　${a.actor}　${a.key}（${projectName(a.projectId)}）：${a.oldValue ?? '預設'} → ${a.newValue ?? '預設'}`;
      li.append(text, button('還原', async () => {
        try {
          await api('POST', `/api/v1/settings/audit/${encodeURIComponent(a.id)}/revert`, { actor: actor() });
          await load();
          status(`已還原：${a.key} 回到 ${a.oldValue ?? '預設'}`);
        } catch (e) {
          status(`還原失敗：${e.message}`);
        }
      }));
      return li;
    }));
  }

  function renderReadOnly(items) {
    $('readOnly').replaceChildren(...items.map((it) => {
      const tr = document.createElement('tr');
      const g = document.createElement('td');
      g.textContent = `${it.group}・${it.label}`;
      const v = document.createElement('td');
      v.textContent = it.value;
      const n = document.createElement('td');
      n.className = 'desc';
      n.textContent = it.note;
      tr.append(g, v, n);
      return tr;
    }));
  }

  async function init() {
    state.projects = await api('GET', '/api/v1/projects');
    for (const p of state.projects) {
      const o = document.createElement('option');
      o.value = p.id;
      o.textContent = `專案：${p.name}`;
      $('scope').append(o);
    }
    $('actor').value = localStorage.getItem('docrefinery.reviewer') || '';
    $('actor').addEventListener('change', () => localStorage.setItem('docrefinery.reviewer', actor()));
    $('scope').addEventListener('change', async () => {
      state.projectId = $('scope').value;
      await load();
      status(`顯示 ${projectName(state.projectId)} 的生效值`);
    });
    await load();
    status('已載入設定');
  }

  init().catch((e) => status(`載入失敗：${e.message}`));
})();
