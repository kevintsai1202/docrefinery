/*
 * Docrefinery 線上檢視工具（唯讀）：顯示解析結果的 Markdown，或本機／貼上的 Markdown、HTML。
 *
 * 作法參考 task-mgr 的 driveMarkdown.ts：
 *   1. Markdown 以 marked（GFM）轉 HTML；HTML 內容直接使用（Markdown 內嵌的 HTML，例如合併儲存格表格，也會保留）。
 *   2. DOMPurify 淨化：移除腳本、事件屬性、可嵌入外部內容或表單的標籤、style 屬性；連結一律開新分頁。
 *   3. 放進沙盒 iframe 的 srcdoc：給 allow-same-origin（讓父頁能操作目錄跳轉、圖片放大，且圖片可走同源的取圖 API），
 *      但「不」給 allow-scripts，因此 iframe 內不可能執行任何腳本。兩個旗標同時給才危險，日後不要加 allow-scripts。
 *   4. srcdoc 文件另有 CSP：只允許圖片（同源、data、https）與內嵌樣式。
 */
(() => {
  'use strict';

  /** 取元素。 */
  const $ = (id) => document.getElementById(id);

  const els = {
    docTitle: $('docTitle'),
    meta: $('meta'),
    toc: $('toc'),
    status: $('status'),
    frame: $('docFrame'),
    raw: $('rawView'),
    fileInput: $('fileInput'),
    pasteBtn: $('pasteBtn'),
    rawBtn: $('rawBtn'),
    downloadBtn: $('downloadBtn'),
    pasteDialog: $('pasteDialog'),
    pasteText: $('pasteText'),
    pasteType: $('pasteType'),
    lightbox: $('lightbox'),
    lightboxImg: $('lightboxImg'),
    lightboxCaption: $('lightboxCaption'),
  };

  /** 一律禁止的標籤（DOMPurify 預設白名單之外再加嚴）。 */
  const FORBID_TAGS = ['style', 'script', 'iframe', 'frame', 'frameset', 'object', 'embed', 'form', 'input',
    'button', 'textarea', 'select', 'link', 'meta', 'base'];

  /** MarkdownRenderer 輸出的頁碼標記。 */
  const PAGE_MARKER = /<!--\s*page\s+(\d+)\s*-->/g;
  /** MarkdownRenderer 輸出的分欄標記：columns N／column i／/columns。 */
  const COLUMN_MARKER = /<!--\s*(?:columns\s+(\d+)|column\s+(\d+)|\/columns)\s*-->/g;

  /** 解析結果 id 格式（UUID）。 */
  const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

  /** 內文樣式（注入 iframe）。 */
  const DOC_STYLE = `
:root { color-scheme: light dark; }
body { margin: 0; background: #fff; color: #1f2933;
  font: 15px/1.75 system-ui, -apple-system, "Segoe UI", "Microsoft JhengHei", "Noto Sans TC", sans-serif; }
.doc { max-width: 1000px; margin: 0 auto; padding: 24px 40px 96px; overflow-wrap: anywhere; }
h1, h2, h3, h4, h5, h6 { line-height: 1.35; margin: 1.5em 0 .6em; font-weight: 700; }
h1 { font-size: 1.7em; padding-bottom: .3em; border-bottom: 1px solid #e5e7eb; }
h2 { font-size: 1.4em; } h3 { font-size: 1.2em; } h4 { font-size: 1.05em; }
p { margin: .65em 0; }
a { color: #2563eb; }
ul, ol { padding-left: 1.6em; }
hr { border: 0; border-top: 1px solid #e5e7eb; margin: 2em 0; }
blockquote { margin: 1em 0; padding: .2em 1em; border-left: 4px solid #cbd5e1; color: #52606d; }
code { background: #f1f5f9; padding: .1em .35em; border-radius: 4px; font-size: .9em;
  font-family: ui-monospace, "Cascadia Code", Consolas, monospace; }
pre { background: #f1f5f9; padding: 12px 14px; border-radius: 8px; overflow: auto; }
pre code { padding: 0; background: none; }
.page-break { margin: 2.6em 0 1.2em; padding: 6px 12px; border-radius: 6px; background: #eef2f7; color: #475569;
  font-size: 12px; font-weight: 600; letter-spacing: .06em; }
.doc > .page-break:first-child { margin-top: 0; }
.cols { display: grid; gap: 2em; margin: 0 0 1em; }
.cols-2 { grid-template-columns: repeat(2, minmax(0, 1fr)); }
.cols-3 { grid-template-columns: repeat(3, minmax(0, 1fr)); }
.cols-4 { grid-template-columns: repeat(4, minmax(0, 1fr)); }
.col { min-width: 0; }
.col + .col { border-left: 1px dashed #cbd5e1; padding-left: 1em; }
@media (max-width: 640px) { .cols { display: block; } .col + .col { border-left: 0; padding-left: 0; } }
.table-wrap { overflow: auto; max-height: 75vh; margin: .8em 0 1.4em; border: 1px solid #d8dee4; border-radius: 8px; }
table { border-collapse: separate; border-spacing: 0; font-size: 13px; line-height: 1.5; min-width: 100%; }
th, td { padding: 6px 10px; border-right: 1px solid #e5e7eb; border-bottom: 1px solid #e5e7eb;
  text-align: left; vertical-align: top; white-space: nowrap; }
th { background: #f6f8fa; font-weight: 600; position: sticky; top: 0; z-index: 1; }
tr > :last-child { border-right: 0; }
tbody tr:nth-child(even) td { background: #fafbfc; }
tbody tr:hover td { background: #eef4ff; }
img { display: block; max-width: 100%; height: auto; margin: .8em auto; border: 1px solid #e5e7eb; border-radius: 6px;
  cursor: zoom-in; }
p > em:only-child { display: block; text-align: center; color: #6b7280; font-size: .9em; font-style: normal; }
.issues { margin: .4em 0 1.2em; padding: 8px 12px; border: 1px solid #e3b341; border-radius: 6px; background: #fff8c5;
  color: #5c3c00; font-size: 13px; }
.issues ul { margin: .3em 0 0; }
@media (prefers-color-scheme: dark) {
  body { background: #111827; color: #e5e7eb; }
  h1, hr { border-color: #273244; }
  a { color: #7cc4ff; }
  code, pre { background: #1f2937; }
  blockquote { border-color: #374151; color: #9ca3af; }
  .page-break { background: #1f2937; color: #9ca3af; }
  .table-wrap { border-color: #273244; }
  th, td { border-color: #273244; }
  th { background: #1a2333; }
  tbody tr:nth-child(even) td { background: #141c2b; }
  tbody tr:hover td { background: #1e293b; }
  img { border-color: #273244; background: #fff; }
  .issues { background: #3b2f0b; border-color: #a16207; color: #fde68a; }
}`;

  /** 目前顯示的內容。 */
  const state = {
    /** 原始文字（Markdown 或 HTML）。 */
    text: '',
    /** 'md' 或 'html'。 */
    type: 'md',
    /** 下載用檔名。 */
    fileName: 'document.md',
    /** 解析結果摘要（僅來源為已解析文件時有值）。 */
    summary: null,
    /** 是否顯示原始碼。 */
    showRaw: false,
  };

  // ---------- 轉換與淨化 ----------

  /** 依副檔名或內容判斷格式。 */
  function detectType(text, fileName) {
    const ext = (fileName || '').toLowerCase().split('.').pop();
    if (ext === 'html' || ext === 'htm') return 'html';
    if (ext === 'md' || ext === 'markdown') return 'md';
    return /^\s*<(!doctype|html|head|body|div|table|p|h[1-6]|section|article)\b/i.test(text) ? 'html' : 'md';
  }

  /** 原始內容 → 未淨化的 HTML。Markdown 的頁碼標記先換成可見的分頁元素（HTML 註解會被淨化掉）。 */
  function toHtml(text, type) {
    if (type === 'html') return text;
    const withPages = text.replace(PAGE_MARKER, (_, n) =>
      `\n\n<div class="page-break" id="page-${n}" data-page="${n}">第 ${n} 頁</div>\n\n`);
    return window.marked.parse(withColumns(withPages), { gfm: true, breaks: false });
  }

  /**
   * 分欄標記換成並排的 div（多欄頁大致還原原本版面）。div 標籤前後留空行，中間內容仍以 Markdown 解析。
   * 欄號 1 開新欄；之後的欄先關上一欄。
   */
  function withColumns(text) {
    return text.replace(COLUMN_MARKER, (_, count, col) => {
      if (count) return `\n\n<div class="cols cols-${Math.min(Number(count), 4)}">\n\n`;
      if (col) return `\n\n${Number(col) > 1 ? '</div>\n' : ''}<div class="col">\n\n`;
      return '\n\n</div>\n</div>\n\n';
    });
  }

  /** DOMPurify 淨化；每次建立新實例，hook 不殘留。 */
  function sanitize(html) {
    const purifier = window.DOMPurify(window);
    purifier.addHook('afterSanitizeAttributes', (node) => {
      if (node.tagName === 'A' && node.getAttribute('href')) {
        node.setAttribute('target', '_blank');
        node.setAttribute('rel', 'noopener noreferrer');
      }
    });
    return purifier.sanitize(html, { FORBID_TAGS, FORBID_ATTR: ['style'], ADD_ATTR: ['target'] });
  }

  /** 組成 iframe srcdoc 的完整文件。 */
  function buildDocument(safeHtml) {
    return '<!doctype html><html lang="zh-Hant"><head><meta charset="utf-8">'
      + '<meta http-equiv="Content-Security-Policy" content="default-src \'none\'; img-src \'self\' data: blob: https:; style-src \'unsafe-inline\'">'
      + '<base target="_blank">'
      + `<style>${DOC_STYLE}</style></head><body><article class="doc">${safeHtml}</article></body></html>`;
  }

  // ---------- 顯示 ----------

  /** 顯示狀態訊息（載入中、錯誤）。 */
  function setStatus(message, isError = false) {
    els.status.hidden = false;
    els.status.classList.toggle('error', isError);
    els.status.textContent = message;
    els.frame.hidden = true;
    els.raw.hidden = true;
  }

  /** 依目前 state 重新渲染。 */
  function render() {
    const safeHtml = sanitize(toHtml(state.text, state.type));
    els.status.hidden = true;
    els.raw.textContent = state.text;
    els.frame.onload = decorate;
    els.frame.srcdoc = buildDocument(safeHtml);
    applyRawToggle();
    els.rawBtn.disabled = false;
    els.downloadBtn.disabled = false;
  }

  /** 原始碼／預覽切換。 */
  function applyRawToggle() {
    els.frame.hidden = state.showRaw;
    els.raw.hidden = !state.showRaw;
    els.rawBtn.classList.toggle('active', state.showRaw);
    els.rawBtn.textContent = state.showRaw ? '預覽' : '原始碼';
  }

  /** iframe 載入後：表格加捲動外框、插入解析問題、圖片可放大、建立目錄。 */
  function decorate() {
    const doc = els.frame.contentDocument;
    if (!doc) return;
    doc.querySelectorAll('table').forEach((table) => {
      if (table.parentElement && table.parentElement.classList.contains('table-wrap')) return;
      const wrap = doc.createElement('div');
      wrap.className = 'table-wrap';
      table.parentNode.insertBefore(wrap, table);
      wrap.appendChild(table);
    });
    insertIssues(doc);
    doc.querySelectorAll('img').forEach((img) => {
      img.addEventListener('click', () => openLightbox(img.currentSrc || img.src, img.alt));
    });
    // 點過 iframe 內容後鍵盤焦點在 iframe 裡，Esc 要在這裡也接
    doc.addEventListener('keydown', closeLightboxOnEscape);
    buildToc(doc);
  }

  /** 把解析問題放到所屬頁面（無頁碼的放在最前面）。文字一律以 textContent 寫入。 */
  function insertIssues(doc) {
    const issues = (state.summary && state.summary.issues) || [];
    if (issues.length === 0) return;
    const box = (list) => {
      const div = doc.createElement('div');
      div.className = 'issues';
      const title = doc.createElement('strong');
      title.textContent = `解析問題（${list.length}）`;
      const ul = doc.createElement('ul');
      list.forEach((issue) => {
        const li = doc.createElement('li');
        li.textContent = (issue.component ? `[${issue.component}] ` : '') + (issue.message || '');
        ul.appendChild(li);
      });
      div.append(title, ul);
      return div;
    };
    const article = doc.querySelector('article.doc');
    const docLevel = issues.filter((i) => i.pageNo == null);
    if (docLevel.length && article) article.prepend(box(docLevel));
    const byPage = new Map();
    issues.filter((i) => i.pageNo != null).forEach((i) => {
      if (!byPage.has(i.pageNo)) byPage.set(i.pageNo, []);
      byPage.get(i.pageNo).push(i);
    });
    byPage.forEach((list, pageNo) => {
      const marker = doc.querySelector(`.page-break[data-page="${pageNo}"]`);
      if (marker) marker.after(box(list));
    });
  }

  /** 依分頁標記與標題建立目錄；捲動時標示目前頁。 */
  function buildToc(doc) {
    els.toc.replaceChildren();
    const targets = Array.from(doc.querySelectorAll('.page-break, h1, h2, h3'));
    if (targets.length === 0) {
      const empty = document.createElement('div');
      empty.className = 'toc-empty';
      empty.textContent = '此內容沒有標題或分頁';
      els.toc.appendChild(empty);
      return;
    }
    const pageLinks = [];
    targets.forEach((target, index) => {
      const a = document.createElement('a');
      a.href = '#';
      const isPage = target.classList.contains('page-break');
      a.className = isPage ? 'page' : target.tagName.toLowerCase();
      a.textContent = target.textContent.trim() || `段落 ${index + 1}`;
      a.title = a.textContent;
      a.addEventListener('click', (e) => {
        e.preventDefault();
        target.scrollIntoView({ behavior: 'smooth', block: 'start' });
      });
      if (isPage) pageLinks.push({ link: a, target });
      els.toc.appendChild(a);
    });
    const win = els.frame.contentWindow;
    let pending = false;
    const updateActive = () => {
      pending = false;
      let current = pageLinks[0];
      for (const p of pageLinks) {
        if (p.target.getBoundingClientRect().top <= 80) current = p;
        else break;
      }
      pageLinks.forEach((p) => p.link.classList.toggle('active', p === current));
    };
    win.addEventListener('scroll', () => {
      if (!pending) {
        pending = true;
        window.requestAnimationFrame(updateActive);
      }
    });
    updateActive();
  }

  /** 上方摘要列。 */
  function renderMeta(items) {
    els.meta.replaceChildren();
    items.forEach(([label, value, cls]) => {
      const span = document.createElement('span');
      if (cls) span.className = cls;
      span.append(`${label} `);
      const b = document.createElement('b');
      b.textContent = value;
      span.appendChild(b);
      els.meta.appendChild(span);
    });
    els.meta.hidden = items.length === 0;
  }

  // ---------- 載入來源 ----------

  /** 載入已解析的文件（摘要 + Markdown）。 */
  async function loadDocument(id) {
    if (!UUID_RE.test(id)) {
      setStatus('網址參數 doc 不是合法的解析結果 id。', true);
      return;
    }
    setStatus('載入中…');
    try {
      const base = `/api/v1/documents/${encodeURIComponent(id)}`;
      const [summaryRes, mdRes] = await Promise.all([fetch(base), fetch(`${base}/markdown`)]);
      if (!summaryRes.ok || !mdRes.ok) {
        setStatus(`找不到解析結果（HTTP ${summaryRes.ok ? mdRes.status : summaryRes.status}）。`, true);
        return;
      }
      const summary = await summaryRes.json();
      state.text = await mdRes.text();
      state.type = 'md';
      state.summary = summary;
      state.fileName = `${(summary.sourceName || 'document').replace(/\.[^.]+$/, '')}.md`;
      els.docTitle.textContent = summary.sourceName || id;
      document.title = `${summary.sourceName || id} — 文件檢視`;
      renderMeta([
        ['引擎', `${summary.engine}${summary.engineVersion ? ' ' + summary.engineVersion : ''}`],
        ['頁數', String(summary.pageCount)],
        ['結構版本', summary.schemaVersion],
        ['解析問題', String((summary.issues || []).length), (summary.issues || []).length ? 'issue-count' : ''],
        ['解析時間', summary.createdAt ? new Date(summary.createdAt).toLocaleString() : '—'],
      ]);
      render();
    } catch (err) {
      setStatus(`載入失敗：${err.message}`, true);
    }
  }

  /** 顯示本機檔案或貼上的內容。 */
  function showLocal(text, type, name, sourceLabel) {
    state.text = text;
    state.type = type;
    state.summary = null;
    state.fileName = name || (type === 'html' ? 'document.html' : 'document.md');
    els.docTitle.textContent = name || sourceLabel;
    document.title = `${name || sourceLabel} — 文件檢視`;
    renderMeta([
      ['來源', sourceLabel],
      ['格式', type === 'html' ? 'HTML' : 'Markdown'],
      ['大小', `${new Blob([text]).size.toLocaleString()} bytes`],
    ]);
    render();
  }

  // ---------- 互動 ----------

  els.fileInput.addEventListener('change', async () => {
    const file = els.fileInput.files && els.fileInput.files[0];
    if (!file) return;
    const text = await file.text();
    showLocal(text, detectType(text, file.name), file.name, '本機檔案');
    els.fileInput.value = '';
  });

  els.pasteBtn.addEventListener('click', () => {
    els.pasteText.value = '';
    els.pasteDialog.showModal();
    els.pasteText.focus();
  });

  els.pasteDialog.addEventListener('close', () => {
    if (els.pasteDialog.returnValue !== 'ok') return;
    const text = els.pasteText.value;
    if (!text.trim()) return;
    const chosen = els.pasteType.value;
    showLocal(text, chosen === 'auto' ? detectType(text, '') : chosen, '', '貼上內容');
  });

  els.rawBtn.addEventListener('click', () => {
    state.showRaw = !state.showRaw;
    applyRawToggle();
  });

  els.downloadBtn.addEventListener('click', () => {
    const type = state.type === 'html' ? 'text/html' : 'text/markdown';
    const url = URL.createObjectURL(new Blob([state.text], { type: `${type};charset=utf-8` }));
    const a = document.createElement('a');
    a.href = url;
    a.download = state.fileName;
    document.body.appendChild(a);
    a.click();
    a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  });

  /** 圖片放大檢視。 */
  function openLightbox(src, caption) {
    els.lightboxImg.src = src;
    els.lightboxImg.alt = caption || '';
    els.lightboxCaption.textContent = caption || '';
    els.lightbox.hidden = false;
  }

  /** Esc 關閉放大檢視。 */
  function closeLightboxOnEscape(e) {
    if (e.key === 'Escape') els.lightbox.hidden = true;
  }

  els.lightbox.addEventListener('click', () => { els.lightbox.hidden = true; });
  document.addEventListener('keydown', closeLightboxOnEscape);

  // ---------- 啟動 ----------

  const docId = new URLSearchParams(window.location.search).get('doc');
  if (docId) loadDocument(docId.trim());
})();
