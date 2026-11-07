/*
 * 表格種類與維度編輯頁（M3 階段 A）。
 * 讀 GET /api/v1/projects/{id}/schema，編輯後以 PUT .../categories、PUT .../dimensions 整批儲存；
 * 伺服器負責驗證（代碼格式、重複、同義詞衝突、改制目標），錯誤訊息直接顯示。
 */
(() => {
  'use strict';

  const $ = (id) => document.getElementById(id);
  const projectId = new URLSearchParams(location.search).get('project');
  const base = `/api/v1/projects/${encodeURIComponent(projectId || '')}`;
  /** 編輯中的資料（與伺服器格式相同）。 */
  const state = { categories: [], dimensions: [] };

  /** 呼叫 API；失敗時丟出含伺服器訊息的錯誤。 */
  async function api(method, path, body) {
    const res = await fetch(path, {
      method,
      headers: body === undefined ? {} : { 'Content-Type': 'application/json' },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    const text = await res.text();
    const data = text ? JSON.parse(text) : null;
    if (!res.ok) throw new Error((data && (data.detail || data.message)) || `HTTP ${res.status}`);
    return data;
  }

  function status(msg) {
    $('status').textContent = msg;
  }

  /** 修改者（存在瀏覽器，下次自動帶入）。 */
  function actorParam() {
    const a = $('actor').value.trim();
    localStorage.setItem('docrefinery.actor', a);
    return a ? `?actor=${encodeURIComponent(a)}` : '';
  }

  /** 「a、b, c」→ ["a","b","c"]。 */
  function splitList(s) {
    return s.split(/[、,，]/).map((x) => x.trim()).filter(Boolean);
  }

  function input(value, label, type = 'text') {
    const el = document.createElement('input');
    el.type = type;
    el.value = value || '';
    el.setAttribute('aria-label', label);
    return el;
  }

  function cell(child, cls) {
    const td = document.createElement('td');
    if (cls) td.className = cls;
    td.append(child);
    return td;
  }

  function removeButton(onClick) {
    const b = document.createElement('button');
    b.type = 'button';
    b.className = 'btn danger';
    b.textContent = '刪除';
    b.addEventListener('click', onClick);
    return b;
  }

  // ---------- 表格種類 ----------

  function renderCategories() {
    $('categoryRows').replaceChildren(...state.categories.map((c, i) => {
      const tr = document.createElement('tr');
      const fields = [
        [input(c.name, '名稱'), (v) => { c.name = v; }],
        [input(c.code, '代碼'), (v) => { c.code = v; }, 'narrow'],
        [input(c.description, '說明'), (v) => { c.description = v; }],
        [input((c.keywords || []).join('、'), '關鍵字'), (v) => { c.keywords = splitList(v); }],
        [input((c.expectedDimensions || []).join('、'), '預期維度代碼'), (v) => { c.expectedDimensions = splitList(v); }],
      ];
      for (const [el, set, cls] of fields) {
        el.addEventListener('input', () => set(el.value));
        tr.append(cell(el, cls));
      }
      tr.append(cell(removeButton(() => { state.categories.splice(i, 1); renderCategories(); })));
      return tr;
    }));
  }

  // ---------- 維度 ----------

  function renderDimensions() {
    $('dimensions').replaceChildren(...state.dimensions.map((d, i) => {
      const box = document.createElement('details');
      box.className = 'dimension';
      const summary = document.createElement('summary');
      summary.textContent = `${d.name || '（未命名）'}（${d.code || '—'}）　${(d.values || []).length} 個標準值`;
      box.append(summary);

      const head = document.createElement('div');
      head.className = 'head';
      const name = input(d.name, '維度名稱');
      name.addEventListener('input', () => { d.name = name.value; });
      const code = input(d.code, '維度代碼');
      code.addEventListener('input', () => { d.code = code.value; });
      const desc = input(d.description, '維度說明');
      desc.addEventListener('input', () => { d.description = desc.value; });
      const req = document.createElement('label');
      const cb = document.createElement('input');
      cb.type = 'checkbox';
      cb.checked = !!d.required;
      cb.addEventListener('change', () => { d.required = cb.checked; });
      req.append(cb, ' 必填');
      head.append(name, code, desc, req, removeButton(() => { state.dimensions.splice(i, 1); renderDimensions(); }));
      box.append(head);

      const table = document.createElement('table');
      table.className = 'grid';
      const thead = document.createElement('thead');
      const htr = document.createElement('tr');
      for (const h of ['標準值', '同義詞', '上層值', '生效日', '失效日', '改制後', '']) {
        const th = document.createElement('th');
        th.textContent = h;
        htr.append(th);
      }
      thead.append(htr);
      const tbody = document.createElement('tbody');
      const renderValues = () => tbody.replaceChildren(...(d.values || []).map((v, j) => {
        const tr = document.createElement('tr');
        const fields = [
          [input(v.value, '標準值'), (x) => { v.value = x; }],
          [input((v.synonyms || []).join('、'), '同義詞'), (x) => { v.synonyms = splitList(x); }],
          [input(v.parentValue, '上層值'), (x) => { v.parentValue = x || null; }, 'narrow'],
          [input(v.validFrom, '生效日', 'date'), (x) => { v.validFrom = x || null; }, 'date'],
          [input(v.validTo, '失效日', 'date'), (x) => { v.validTo = x || null; }, 'date'],
          [input(v.replacedBy, '改制後'), (x) => { v.replacedBy = x || null; }, 'narrow'],
        ];
        for (const [el, set, cls] of fields) {
          el.addEventListener('input', () => set(el.value));
          tr.append(cell(el, cls));
        }
        tr.append(cell(removeButton(() => { d.values.splice(j, 1); renderValues(); })));
        return tr;
      }));
      renderValues();
      table.append(thead, tbody);
      const add = document.createElement('button');
      add.type = 'button';
      add.className = 'btn';
      add.textContent = '新增標準值';
      add.addEventListener('click', () => {
        d.values = d.values || [];
        d.values.push({ value: '', synonyms: [], source: 'USER' });
        renderValues();
      });
      box.append(table, add);
      return box;
    }));
  }

  // ---------- 載入、儲存 ----------

  function apply(schema) {
    state.categories = schema.categories;
    state.dimensions = schema.dimensions;
    renderCategories();
    renderDimensions();
  }

  async function load() {
    if (!projectId) {
      status('網址缺少 project 參數');
      return;
    }
    $('actor').value = localStorage.getItem('docrefinery.actor') || '';
    try {
      const p = await api('GET', base);
      $('projectTitle').textContent = `${p.name}　表格種類與維度`;
      apply(await api('GET', `${base}/schema`));
      status(`表格種類 ${state.categories.length} 個、維度 ${state.dimensions.length} 個`);
    } catch (e) {
      status(`載入失敗：${e.message}`);
    }
  }

  async function save(kind) {
    try {
      const body = kind === 'categories' ? state.categories : state.dimensions;
      apply(await api('PUT', `${base}/schema/${kind}${actorParam()}`, body));
      status(kind === 'categories' ? '表格種類已儲存' : '維度已儲存');
    } catch (e) {
      status(`儲存失敗：${e.message}`);
    }
  }

  async function applyTemplate() {
    try {
      apply(await api('POST', `${base}/schema/apply-template${actorParam()}`));
      status('已補上領域範本的項目（既有項目不覆蓋）');
    } catch (e) {
      status(`套用失敗：${e.message}`);
    }
  }

  async function history() {
    try {
      const list = await api('GET', `${base}/schema/history`);
      $('historyList').replaceChildren(...list.map((h) => {
        const li = document.createElement('li');
        const what = h.oldValue == null ? '新增' : (h.newValue == null ? '刪除' : '修改');
        const code = document.createElement('code');
        code.textContent = h.target;
        li.append(`${new Date(h.changedAt).toLocaleString()}　${h.actor}　${what} `, code);
        return li;
      }));
      $('historyPanel').hidden = false;
    } catch (e) {
      status(`讀取紀錄失敗：${e.message}`);
    }
  }

  $('addCategory').addEventListener('click', () => {
    state.categories.push({ code: '', name: '', description: '', keywords: [], expectedDimensions: [], source: 'USER' });
    renderCategories();
  });
  $('addDimension').addEventListener('click', () => {
    state.dimensions.push({ code: '', name: '', description: '', required: false, source: 'USER', values: [] });
    renderDimensions();
  });
  $('saveCategories').addEventListener('click', () => save('categories'));
  $('saveDimensions').addEventListener('click', () => save('dimensions'));
  $('templateBtn').addEventListener('click', applyTemplate);
  $('historyBtn').addEventListener('click', history);
  load();
})();
