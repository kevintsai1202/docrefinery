/*
 * 查詢頁：POST /api/v1/projects/{id}/query 取得 run id，以 EventSource 連 /api/v1/query-runs/{run}/events 即時顯示每一步；
 * 結束後顯示回答與引用，或反問（選項按鈕＋自行填寫），回答反問時帶 answers 重新提問。
 */
(() => {
  'use strict';

  const $ = (id) => document.getElementById(id);
  const projectId = new URLSearchParams(location.search).get('project');
  const STATUS = { RUNNING: '執行中', DONE: '完成', FAILED: '失敗', SKIPPED: '略過' };
  /** 目前的問題與已回答的反問（{條件: 回答}）。 */
  let current = { question: '', answers: {} };
  let source = null;

  async function getJson(path, options) {
    const res = await fetch(path, options);
    if (!res.ok) throw new Error(`HTTP ${res.status}：${(await res.text()).slice(0, 200)}`);
    return res.json();
  }

  function el(tag, cls, text) {
    const e = document.createElement(tag);
    if (cls) e.className = cls;
    if (text != null) e.textContent = text;
    return e;
  }

  /** 提問（question 不變時沿用已回答的反問）。 */
  async function ask(question, answers) {
    current = { question, answers: answers || {} };
    $('clarifyPanel').hidden = true;
    $('answerPanel').hidden = true;
    $('stepsPanel').hidden = false;
    $('steps').replaceChildren();
    $('status').textContent = '提問中…';
    try {
      const r = await getJson(`/api/v1/projects/${encodeURIComponent(projectId)}/query`, {
        method: 'POST', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ question, answers: current.answers, strategy: $('strategy').value || null }),
      });
      watch(r.runId);
    } catch (e) {
      $('status').textContent = `提問失敗：${e.message}`;
    }
  }

  /** SSE 即時顯示執行紀錄。 */
  function watch(runId) {
    if (source) source.close();
    source = new EventSource(`/api/v1/query-runs/${encodeURIComponent(runId)}/events`);
    source.addEventListener('run', (e) => render(JSON.parse(e.data)));
    source.addEventListener('done', () => { source.close(); loadHistory(); });
  }

  function render(v) {
    const run = v.run;
    $('runMeta').textContent = `類型 ${run.questionType || '—'}　策略 ${run.strategy || '—'}　狀態 ${run.status}`;
    $('steps').replaceChildren(...v.steps.map(stepItem));
    $('status').textContent = run.status === 'RUNNING' ? '處理中…' : `完成（${run.status}）`;
    if (run.status === 'FAILED') {
      $('status').textContent = `失敗：${run.error || ''}`;
    }
    const o = v.outcome;
    if (!o) return;
    if (o.kind === 'CLARIFY') {
      showClarification(o.clarification);
    } else {
      showAnswer(o);
    }
  }

  /** 一個步驟：狀態、成果摘要；檢索步驟展開 trace（每一步的數量、token、耗時）。 */
  function stepItem(s) {
    const li = el('li');
    li.append(`${s.label}　`, el('span', `chip s-${s.status}`, STATUS[s.status] || s.status));
    const d = Object.assign({}, s.detail || {});
    const trace = d.trace;
    delete d.trace;
    if (Object.keys(d).length) li.append(el('div', 'detail', JSON.stringify(d, null, 0)));
    if (Array.isArray(trace)) {
      const table = el('table', 'trace');
      for (const t of trace) {
        const tr = el('tr');
        for (const c of [t.step, `${t.in} → ${t.out}`, t.tokens ? `${t.tokens} token` : '', `${t.millis} ms`, t.note]) {
          tr.append(el('td', null, String(c)));
        }
        table.append(tr);
      }
      li.append(table);
    }
    return li;
  }

  function showClarification(c) {
    $('clarifyPanel').hidden = false;
    $('clarifyQuestion').textContent = c.question;
    $('clarifyOptions').replaceChildren(...c.options.map((opt) => {
      const b = el('button', null, opt);
      b.type = 'button';
      b.addEventListener('click', () => ask(current.question, { ...current.answers, [c.key]: opt }));
      return b;
    }));
    $('clarifyOtherBtn').onclick = () => {
      const v = $('clarifyOther').value.trim();
      if (v) ask(current.question, { ...current.answers, [c.key]: v });
    };
  }

  function showAnswer(o) {
    $('answerPanel').hidden = false;
    $('answer').textContent = o.answer;
    $('answerMeta').textContent = `策略 ${o.strategy || '—'}　依據 ${o.support == null ? '未檢查' : o.support.toFixed(2)}`
      + `　送 LLM 約 ${o.contextTokens} token`;
    $('citations').replaceChildren(...o.citations.map((c) => {
      const li = el('li', null, `〔${c.n}〕${c.sourceName}　第 ${c.pageFrom}${c.pageTo > c.pageFrom ? '～' + c.pageTo : ''} 頁`
        + `　${c.kind}${c.label ? '　' + c.label : ''}`);
      return li;
    }));
  }

  /** 最近的提問：點一下看那次的過程與結果。 */
  async function loadHistory() {
    const runs = await getJson(`/api/v1/projects/${encodeURIComponent(projectId)}/query-runs`).catch(() => []);
    $('history').replaceChildren(...runs.map((r) => {
      const li = el('li');
      const a = el('a', null, r.question);
      a.addEventListener('click', async () => {
        $('stepsPanel').hidden = false;
        render(await getJson(`/api/v1/query-runs/${encodeURIComponent(r.id)}`));
      });
      li.append(a, `　${r.status}　${new Date(r.createdAt).toLocaleString()}`);
      return li;
    }));
  }

  async function init() {
    if (!projectId) {
      $('status').textContent = '網址缺少 project 參數';
      return;
    }
    const p = await getJson(`/api/v1/projects/${encodeURIComponent(projectId)}`).catch(() => null);
    $('projectTitle').textContent = p ? `${p.name}　查詢` : '查詢';
    $('askBtn').addEventListener('click', () => {
      const q = $('question').value.trim();
      if (q) ask(q, {});
    });
    loadHistory();
  }

  init();
})();
