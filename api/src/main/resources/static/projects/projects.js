/*
 * 專案設定頁：選領域建立專案 → 取 AI 建議議題 → 勾選並補充 → 儲存（PUT 整批取代）。
 * 所有文字以 textContent／value 寫入，不使用 innerHTML（AI 回傳與使用者輸入都不當 HTML）。
 */
(() => {
  'use strict';

  const $ = (id) => document.getElementById(id);
  /** 目前狀態：領域清單、選中的專案、編輯中的議題（含勾選）。 */
  const state = { domains: [], project: null, topics: [] };

  /** 呼叫 API；失敗時丟出含伺服器訊息（ProblemDetail.detail）的錯誤。 */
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

  function domainName(id) {
    const d = state.domains.find((x) => x.id === id);
    return d ? d.name : (id || '未指定領域');
  }

  async function loadDomains() {
    state.domains = await api('GET', '/api/v1/domains');
    const sel = $('newDomain');
    sel.replaceChildren(...state.domains.map((d) => {
      const o = document.createElement('option');
      o.value = d.id;
      o.textContent = d.name;
      return o;
    }));
    showDomainDesc();
  }

  function showDomainDesc() {
    const d = state.domains.find((x) => x.id === $('newDomain').value);
    $('domainDesc').textContent = d ? (d.description || '') : '';
  }

  async function loadProjects(selectId) {
    const projects = await api('GET', '/api/v1/projects');
    $('projectList').replaceChildren(...projects.map((p) => {
      const li = document.createElement('li');
      const b = document.createElement('button');
      b.type = 'button';
      b.textContent = p.name;
      b.dataset.id = p.id;
      if (state.project && state.project.id === p.id) {
        b.setAttribute('aria-current', 'true');
      }
      b.addEventListener('click', () => selectProject(p.id));
      li.append(b);
      return li;
    }));
    if (selectId) {
      await selectProject(selectId);
    }
  }

  async function selectProject(id) {
    const p = await api('GET', `/api/v1/projects/${encodeURIComponent(id)}`);
    state.project = p;
    // 已儲存的議題預設勾選
    state.topics = p.topics.map((t) => ({ ...t, checked: true }));
    $('empty').hidden = true;
    $('detail').hidden = false;
    $('projectTitle').textContent = p.name;
    $('schemaLink').href = `schema.html?project=${encodeURIComponent(p.id)}`;
    $('progressLink').href = `progress.html?project=${encodeURIComponent(p.id)}`;
    $('queryLink').href = `query.html?project=${encodeURIComponent(p.id)}`;
    $('reviewLink').href = `review.html?project=${encodeURIComponent(p.id)}`;
    $('graphLink').href = `graph.html?project=${encodeURIComponent(p.id)}`;
    $('auditLink').href = `audit.html?project=${encodeURIComponent(p.id)}`;
    $('projectDomain').textContent = `領域：${domainName(p.domain)}`;
    $('suggestBtn').disabled = !p.domain;
    for (const b of $('projectList').querySelectorAll('button')) {
      b.toggleAttribute('aria-current', b.dataset.id === p.id);
      if (b.dataset.id === p.id) b.setAttribute('aria-current', 'true');
    }
    renderTopics();
    await loadReview();
    status('');
  }

  /** 待審清單：歸到「其他」或信心低的切塊。 */
  async function loadReview() {
    const items = await api('GET', `/api/v1/projects/${encodeURIComponent(state.project.id)}/review`);
    // 選項只用已儲存的議題（尚未儲存的勾選不算），加上「其他」
    const options = [...state.project.topics.map((t) => t.name), '其他'];
    $('reviewList').replaceChildren(...items.map((it) => reviewRow(it, options)));
    $('reviewEmpty').hidden = items.length > 0;
  }

  function reviewRow(it, options) {
    const li = document.createElement('li');
    const info = document.createElement('div');
    const meta = document.createElement('div');
    meta.className = 'meta';
    const path = (it.headingPath || []).join(' > ');
    meta.textContent = `${it.sourceName}・第 ${it.pageFrom} 頁${path ? '・' + path : ''}・AI：${it.aiTopic}（${it.confidence.toFixed(2)}）`;
    const excerpt = document.createElement('div');
    excerpt.className = 'excerpt';
    excerpt.textContent = it.content.length > 160 ? it.content.slice(0, 160) + '…' : it.content;
    info.append(meta, excerpt);
    const sel = document.createElement('select');
    sel.setAttribute('aria-label', `切塊 ${it.chunkId} 的議題`);
    for (const name of options) {
      const o = document.createElement('option');
      o.value = name;
      o.textContent = name;
      o.selected = name === it.topic;
      sel.append(o);
    }
    const btn = document.createElement('button');
    btn.type = 'button';
    btn.className = 'btn';
    btn.textContent = '確認';
    btn.setAttribute('aria-label', `確認 ${it.chunkId}`);
    btn.addEventListener('click', async () => {
      btn.disabled = true;
      try {
        await api('PUT', `/api/v1/documents/${encodeURIComponent(it.documentId)}/topics/${encodeURIComponent(it.chunkId)}`,
          { topic: sel.value, reviewer: $('reviewer').value.trim() });
        li.remove();
        $('reviewEmpty').hidden = $('reviewList').children.length > 0;
        status(`已確認：${sel.value}`);
      } catch (e) {
        btn.disabled = false;
        status(`確認失敗：${e.message}`);
      }
    });
    li.append(info, sel, btn);
    return li;
  }

  function renderTopics() {
    $('topicList').replaceChildren(...state.topics.map((t, i) => {
      const li = document.createElement('li');
      const cb = document.createElement('input');
      cb.type = 'checkbox';
      cb.checked = t.checked;
      cb.setAttribute('aria-label', `使用議題 ${t.name}`);
      cb.addEventListener('change', () => { t.checked = cb.checked; count(); });
      const name = document.createElement('strong');
      name.textContent = t.name;
      const desc = document.createElement('input');
      desc.type = 'text';
      desc.value = t.description || '';
      desc.setAttribute('aria-label', `${t.name} 的說明`);
      desc.addEventListener('input', () => { t.description = desc.value; });
      const tag = document.createElement('span');
      tag.className = 'tag';
      tag.textContent = t.source === 'AI' ? 'AI 建議' : '自行補充';
      li.append(cb, name, desc, tag);
      li.dataset.index = String(i);
      return li;
    }));
    count();
  }

  function count() {
    const n = state.topics.filter((t) => t.checked).length;
    $('topicCount').textContent = `已勾選 ${n} 個`;
  }

  async function createProject() {
    const name = $('newName').value.trim();
    if (!name) {
      status('請輸入專案名稱');
      return;
    }
    try {
      const p = await api('POST', '/api/v1/projects', { name, domain: $('newDomain').value });
      $('newName').value = '';
      state.project = p;
      await loadProjects(p.id);
      status(`已建立專案「${p.name}」，可取得 AI 建議議題`);
    } catch (e) {
      status(`建立失敗：${e.message}`);
    }
  }

  async function suggest() {
    const btn = $('suggestBtn');
    btn.disabled = true;
    status('AI 產生建議中…');
    try {
      const r = await api('POST', `/api/v1/projects/${encodeURIComponent(state.project.id)}/topic-suggestions`);
      const existing = new Set(state.topics.map((t) => t.name));
      let added = 0;
      for (const t of r.topics) {
        if (!existing.has(t.name)) {
          state.topics.push({ name: t.name, description: t.description || '', source: 'AI', checked: true });
          added++;
        }
      }
      renderTopics();
      status(`AI 建議 ${r.topics.length} 個議題（新增 ${added} 個），請勾選需要的後儲存`);
    } catch (e) {
      status(`取得建議失敗：${e.message}`);
    } finally {
      btn.disabled = false;
    }
  }

  function addTopic() {
    const name = $('addName').value.trim();
    if (!name) {
      status('請輸入議題名稱');
      return;
    }
    if (state.topics.some((t) => t.name === name)) {
      status(`已有議題「${name}」`);
      return;
    }
    state.topics.push({ name, description: $('addDesc').value.trim(), source: 'USER', checked: true });
    $('addName').value = '';
    $('addDesc').value = '';
    renderTopics();
  }

  async function save() {
    const chosen = state.topics.filter((t) => t.checked)
      .map((t) => ({ name: t.name, description: t.description, source: t.source }));
    try {
      const p = await api('PUT', `/api/v1/projects/${encodeURIComponent(state.project.id)}/topics`, chosen);
      state.project = p;
      state.topics = p.topics.map((t) => ({ ...t, checked: true }));
      renderTopics();
      await loadReview();
      status(`已儲存 ${p.topics.length} 個議題`);
    } catch (e) {
      status(`儲存失敗：${e.message}`);
    }
  }

  // 覆核者名稱記在瀏覽器，下次不必重填（沒有登入機制前的權宜作法）
  $('reviewer').value = localStorage.getItem('docrefinery.reviewer') || '';
  $('reviewer').addEventListener('change', () => localStorage.setItem('docrefinery.reviewer', $('reviewer').value.trim()));
  $('newDomain').addEventListener('change', showDomainDesc);
  $('createBtn').addEventListener('click', createProject);
  $('suggestBtn').addEventListener('click', suggest);
  $('addBtn').addEventListener('click', addTopic);
  $('saveBtn').addEventListener('click', save);

  Promise.all([loadDomains(), loadProjects()])
    .then(() => status('選擇專案或建立新專案'))
    .catch((e) => status(`載入失敗：${e.message}`));
})();
