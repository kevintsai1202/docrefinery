/*
 * Docrefinery 線上文件與附件檢視工具：
 *   1. 左側邊欄顯示專案清單與文件目錄；點選專案後右側上方顯示「檔案清單」與「附件清單」雙標籤選單。
 *   2. 點選檔案可檢視解析後的 Markdown／HTML 正文；點選附件（圖檔或表格）可檢視高解析圖檔或表格結構化內容。
 *   3. 表格資料提供線上直接修正（標題、單位、分類與每一格事實的標籤、期間、原始文字、數值），儲存後自動重新對齊。
 *   4. 安全：Markdown 以 marked 轉 HTML，經 DOMPurify 淨化後放入沙盒 iframe（allow-same-origin 但不給 allow-scripts）。
 */
(() => {
  'use strict';

  /** 依元素 ID 取得 DOM 節點。 */
  const $ = (id) => document.getElementById(id);

  /** 頁面主要 DOM 元素集合。 */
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

    // 專案與標籤選單相關元素
    projectList: $('projectList'),
    refreshProjectsBtn: $('refreshProjectsBtn'),
    workspaceHeader: $('workspaceHeader'),
    tabFilesBtn: $('tabFilesBtn'),
    tabAttachmentsBtn: $('tabAttachmentsBtn'),
    filesCountBadge: $('filesCountBadge'),
    attachmentsCountBadge: $('attachmentsCountBadge'),
    filesBar: $('filesBar'),
    attachmentsBar: $('attachmentsBar'),
    fileListStrip: $('fileListStrip'),
    attachmentListStrip: $('attachmentListStrip'),
    attachmentDocFilter: $('attachmentDocFilter'),
    imgCountText: $('imgCountText'),
    tblCountText: $('tblCountText'),

    // 圖檔檢視器相關元素
    imageViewer: $('imageViewer'),
    imgViewTitle: $('imgViewTitle'),
    imgViewSub: $('imgViewSub'),
    imgViewTarget: $('imgViewTarget'),
    imgViewDetails: $('imgViewDetails'),
    imgOpenDocBtn: $('imgOpenDocBtn'),
    imgZoomBtn: $('imgZoomBtn'),

    // 表格檢視與修正器相關元素
    tableViewer: $('tableViewer'),
    tblViewHeading: $('tblViewHeading'),
    tblViewSub: $('tblViewSub'),
    tblOpenDocBtn: $('tblOpenDocBtn'),
    tblAddFactRowBtn: $('tblAddFactRowBtn'),
    tblSaveBtn: $('tblSaveBtn'),
    tblSaveBanner: $('tblSaveBanner'),
    tblTitleInput: $('tblTitleInput'),
    tblUnitInput: $('tblUnitInput'),
    tblTypeInput: $('tblTypeInput'),
    tblCategoryInput: $('tblCategoryInput'),
    tblNeedsReviewInput: $('tblNeedsReviewInput'),
    tblIssuesBox: $('tblIssuesBox'),
    rawGridDetails: $('rawGridDetails'),
    rawGridContainer: $('rawGridContainer'),
    factsDetailsPanel: $('factsDetailsPanel'),
    factsSummaryCount: $('factsSummaryCount'),
    factsEditorBody: $('factsEditorBody'),
  };

  /** 一律禁止的標籤（DOMPurify 預設白名單之外再加嚴）。 */
  const FORBID_TAGS = ['style', 'script', 'iframe', 'frame', 'frameset', 'object', 'embed', 'form', 'input',
    'button', 'textarea', 'select', 'link', 'meta', 'base'];

  /** MarkdownRenderer 輸出的頁碼標記。 */
  const PAGE_MARKER = /<!--\s*page\s+(\d+)\s*-->/g;
  /** MarkdownRenderer 輸出的分欄標記：columns N／column i／/columns。 */
  const COLUMN_MARKER = /<!--\s*(?:columns\s+(\d+)|column\s+(\d+)|\/columns)\s*-->/g;

  /** 解析結果或文件 id 格式（UUID）。 */
  const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

  /** 內文樣式（注入沙盒 iframe）。 */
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

  /** 檢視器全域狀態物件。 */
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

    /** 所有專案清單。 */
    projects: [],
    /** 目前選取的專案 id。 */
    currentProjectId: null,
    /** 目前選取的頁籤：'files' 或 'attachments'。 */
    activeTab: 'files',
    /** 目前選取專案的檔案清單。 */
    projectDocs: [],
    /** 目前開啟檢視的文件 id。 */
    currentDocId: null,

    /** 目前選取專案的圖檔附件清單。 */
    projectImages: [],
    /** 目前選取專案的已入庫表格附件清單。 */
    projectTables: [],
    /** 目前選取專案未入庫但存在於解析結果中的原始表格清單（如預設專案）。 */
    projectRawTables: [],
    /** 附件類型篩選：'all' | 'image' | 'table'。 */
    attachmentTypeFilter: 'all',
    /** 附件檔案篩選（documentId 或空字串）。 */
    attachmentDocIdFilter: '',
    /** 目前選取的附件鍵值（例如 'img:docId:blockId'、'tbl:tableId' 或 'rawtbl:docId:pageNo:blockId'）。 */
    activeAttachmentKey: null,
    /** 目前正在檢視或編輯的表格完整資料。 */
    currentTableFull: null,
    /** 二維表格是否已被點兩下（inline edit）修改過。 */
    gridModified: false,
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

  // ---------- 顯示模式切換 ----------

  /** 隱藏附件檢視區（切回文件檢視模式時呼叫）。 */
  function hideAttachmentViewers() {
    els.imageViewer.hidden = true;
    els.tableViewer.hidden = true;
  }

  /** 顯示狀態訊息（載入中、錯誤）。 */
  function setStatus(message, isError = false) {
    hideAttachmentViewers();
    els.status.hidden = false;
    els.status.classList.toggle('error', isError);
    els.status.textContent = message;
    els.frame.hidden = true;
    els.raw.hidden = true;
  }

  /** 依目前 state 重新渲染文件內容（Markdown / HTML）。 */
  function render() {
    hideAttachmentViewers();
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
    hideAttachmentViewers();
    els.frame.hidden = state.showRaw;
    els.raw.hidden = !state.showRaw;
    els.rawBtn.classList.toggle('active', state.showRaw);
    els.rawBtn.textContent = state.showRaw ? '預覽' : '原始碼';
  }

  /** iframe 載入後：表格加捲動外框、支援點兩下直接 inline edit 表格儲存格、插入解析問題、圖片可放大、建立目錄。 */
  function decorate() {
    const doc = els.frame.contentDocument;
    if (!doc) return;
    doc.querySelectorAll('table').forEach((table, tableIdx) => {
      if (!table.parentElement || !table.parentElement.classList.contains('table-wrap')) {
        const wrap = doc.createElement('div');
        wrap.className = 'table-wrap';
        table.parentNode.insertBefore(wrap, table);
        wrap.appendChild(table);
      }
      enableIframeTableInlineEdit(doc, table, tableIdx);
    });
    insertIssues(doc);
    doc.querySelectorAll('img').forEach((img) => {
      img.addEventListener('click', () => openLightbox(img.currentSrc || img.src, img.alt));
    });
    doc.addEventListener('keydown', closeLightboxOnEscape);
    buildToc(doc);
  }

  /**
   * 讓文件預覽（iframe）內的表格也支援「點兩下（dblclick）」直接 inline edit，
   * 若為已存入後端的文件則修改後自動浮出「💾 儲存此表格修正」按鈕。
   */
  function enableIframeTableInlineEdit(doc, table, tableIdx) {
    table.querySelectorAll('th, td').forEach((cell) => {
      cell.style.cursor = 'pointer';
      cell.title = '點兩下（Double-click）可直接修改此儲存格';
      cell.addEventListener('dblclick', (e) => {
        e.stopPropagation();
        if (cell.querySelector('input')) return;
        const oldVal = cell.textContent || '';
        const input = doc.createElement('input');
        input.type = 'text';
        input.value = oldVal;
        input.style.cssText = 'width:100%;min-width:80px;padding:3px 6px;border:2px solid #2563eb;border-radius:4px;font:inherit;box-sizing:border-box;';
        cell.textContent = '';
        cell.appendChild(input);
        input.focus();
        input.select();

        let done = false;
        const finish = (commit) => {
          if (done) return;
          done = true;
          const nextVal = commit ? input.value.trim() : oldVal;
          cell.textContent = nextVal;
          if (commit && nextVal !== oldVal) {
            cell.style.background = '#fffbeb';
            cell.style.boxShadow = 'inset 0 0 0 1.5px #f59e0b';
            showIframeTableSaveToast(table, tableIdx);
          }
        };
        input.addEventListener('keydown', (ke) => {
          if (ke.key === 'Enter') { ke.preventDefault(); finish(true); }
          else if (ke.key === 'Escape') { ke.preventDefault(); finish(false); }
        });
        input.addEventListener('blur', () => finish(true));
      });
    });
  }

  /** 當使用者在文件預覽（iframe）內雙擊修改表格後，在右下角顯示儲存按鈕。 */
  function showIframeTableSaveToast(tableEl, tableIdx) {
    let toast = document.getElementById('iframeTableSaveToast');
    if (!toast) {
      toast = document.createElement('div');
      toast.id = 'iframeTableSaveToast';
      toast.className = 'iframe-table-save-toast';
      document.body.appendChild(toast);
    }
    toast.replaceChildren();
    const msg = document.createElement('span');
    msg.textContent = '✏️ 已修改表格儲存格';
    const saveBtn = document.createElement('button');
    saveBtn.type = 'button';
    saveBtn.className = 'btn-primary';
    saveBtn.textContent = '💾 儲存表格修正';
    const closeBtn = document.createElement('button');
    closeBtn.type = 'button';
    closeBtn.className = 'btn-outline';
    closeBtn.style.color = '#fff';
    closeBtn.style.background = 'transparent';
    closeBtn.textContent = '關閉';
    closeBtn.onclick = () => toast.remove();

    saveBtn.onclick = async () => {
      saveBtn.disabled = true;
      saveBtn.textContent = '儲存中…';
      try {
        const grid = Array.from(tableEl.querySelectorAll('tr')).map((tr) =>
          Array.from(tr.querySelectorAll('th, td')).map((c) => (c.textContent || '').trim())
        );
        // 嘗試對應目前已載入專案中該文件的第 tableIdx 個表格（已入庫或未入庫原始表）
        const docTables = state.projectTables.filter((t) => t.documentId === state.currentDocId);
        const docRawTables = state.projectRawTables.filter((t) => t.documentId === state.currentDocId);
        if (docTables[tableIdx]) {
          const t = docTables[tableIdx];
          const res = await fetch(`/api/v1/tables/${encodeURIComponent(t.id)}`, {
            method: 'PUT',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({
              title: t.title,
              unit: t.unit,
              tableType: t.tableType,
              categoryCode: t.categoryCode,
              needsReview: false,
              grid,
              facts: null,
            }),
          });
          if (!res.ok) throw new Error(`HTTP ${res.status}`);
        } else if (docRawTables[tableIdx]) {
          const rt = docRawTables[tableIdx];
          const res = await fetch(`/api/v1/documents/${encodeURIComponent(state.currentDocId)}/raw-tables`, {
            method: 'PUT',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({
              pageNo: rt.pageNo,
              blockId: rt.blockId,
              caption: rt.caption,
              grid,
            }),
          });
          if (!res.ok) throw new Error(`HTTP ${res.status}`);
        }
        msg.textContent = '✅ 已成功儲存表格修正！';
        setTimeout(() => toast.remove(), 2200);
      } catch (err) {
        msg.textContent = `❌ 儲存失敗：${err.message}`;
        saveBtn.disabled = false;
        saveBtn.textContent = '💾 重試儲存';
      }
    };
    toast.append(msg, saveBtn, closeBtn);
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
        if (!els.imageViewer.hidden || !els.tableViewer.hidden) {
          hideAttachmentViewers();
          applyRawToggle();
        }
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

  // ---------- 專案清單、檔案清單與附件清單 ----------

  /** 載入左側所有專案清單。 */
  async function loadProjects(preferredProjectId = null) {
    try {
      const res = await fetch('/api/v1/projects');
      if (!res.ok) return;
      const projects = await res.json();
      state.projects = Array.isArray(projects) ? projects : [];
      renderProjectList();

      if (preferredProjectId && state.projects.some((p) => p.id === preferredProjectId)) {
        await selectProject(preferredProjectId, { autoOpenFirstDoc: false });
      } else if (!state.currentProjectId && state.projects.length > 0 && !state.currentDocId) {
        // 若網址沒有指定 ?doc=，自動選取第一個有檔案的專案或第一個專案
        await selectProject(state.projects[0].id, { autoOpenFirstDoc: false });
      }
    } catch (_) {
      // 單機離線檢視時若後端未啟動不影響貼上內容功能
    }
  }

  /** 渲染左側專案清單。 */
  function renderProjectList() {
    els.projectList.replaceChildren();
    if (state.projects.length === 0) {
      const empty = document.createElement('div');
      empty.className = 'toc-empty';
      empty.textContent = '尚無專案';
      els.projectList.appendChild(empty);
      return;
    }
    state.projects.forEach((proj) => {
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'project-item' + (proj.id === state.currentProjectId ? ' active' : '');
      const nameSpan = document.createElement('span');
      nameSpan.textContent = proj.name || '未命名專案';
      nameSpan.style.overflow = 'hidden';
      nameSpan.style.textOverflow = 'ellipsis';
      nameSpan.style.whiteSpace = 'nowrap';
      btn.appendChild(nameSpan);

      if (proj.domain) {
        const tag = document.createElement('span');
        tag.className = 'project-domain-tag';
        tag.textContent = proj.domain;
        btn.appendChild(tag);
      }
      btn.addEventListener('click', () => {
        selectProject(proj.id, { autoOpenFirstDoc: true });
      });
      els.projectList.appendChild(btn);
    });
  }

  /** 點選某個專案：載入該專案的檔案清單與附件清單。 */
  async function selectProject(projectId, options = { autoOpenFirstDoc: false }) {
    state.currentProjectId = projectId;
    renderProjectList();
    els.workspaceHeader.hidden = false;

    try {
      const [docsRes, attRes] = await Promise.all([
        fetch(`/api/v1/projects/${encodeURIComponent(projectId)}/documents`),
        fetch(`/api/v1/projects/${encodeURIComponent(projectId)}/attachments`),
      ]);
      state.projectDocs = docsRes.ok ? await docsRes.json() : [];
      const attData = attRes.ok ? await attRes.json() : { images: [], tables: [], rawTables: [] };
      state.projectImages = Array.isArray(attData.images) ? attData.images : [];
      state.projectTables = Array.isArray(attData.tables) ? attData.tables : [];
      state.projectRawTables = Array.isArray(attData.rawTables) ? attData.rawTables : [];

      const totalTables = state.projectTables.length + state.projectRawTables.length;
      els.filesCountBadge.textContent = String(state.projectDocs.length);
      els.attachmentsCountBadge.textContent = String(state.projectImages.length + totalTables);
      els.imgCountText.textContent = `(${state.projectImages.length})`;
      els.tblCountText.textContent = `(${totalTables})`;

      populateAttachmentDocFilter();
      renderFileStrip();
      renderAttachmentStrip();

      if (options.autoOpenFirstDoc) {
        if (state.activeTab === 'files') {
          const firstParsed = state.projectDocs.find((d) => d.taskStatus === 'PARSED');
          if (firstParsed) {
            await loadDocument(firstParsed.documentId, { skipProjectSync: true });
          } else if (state.projectDocs.length === 0) {
            setStatus('此專案目前尚未上傳任何檔案。');
          }
        } else {
          // 若目前在附件清單頁籤，自動開啟第一個附件
          openFirstAvailableAttachment();
        }
      }
    } catch (err) {
      setStatus(`載入專案資料失敗：${err.message}`, true);
    }
  }

  /** 切換右側上方標籤選單（檔案清單 vs 附件清單）。 */
  function switchWorkspaceTab(tab) {
    state.activeTab = tab;
    const isFiles = tab === 'files';
    els.tabFilesBtn.classList.toggle('active', isFiles);
    els.tabFilesBtn.setAttribute('aria-selected', String(isFiles));
    els.tabAttachmentsBtn.classList.toggle('active', !isFiles);
    els.tabAttachmentsBtn.setAttribute('aria-selected', String(!isFiles));
    els.filesBar.hidden = !isFiles;
    els.attachmentsBar.hidden = isFiles;

    if (isFiles) {
      hideAttachmentViewers();
      if (state.text) {
        applyRawToggle();
      } else if (state.projectDocs.length > 0) {
        const firstParsed = state.projectDocs.find((d) => d.taskStatus === 'PARSED');
        if (firstParsed) loadDocument(firstParsed.documentId, { skipProjectSync: true });
      }
    } else {
      renderAttachmentStrip();
      if (!state.activeAttachmentKey) {
        openFirstAvailableAttachment();
      }
    }
  }

  /** 更新附件清單中的「依檔案篩選」下拉選單。 */
  function populateAttachmentDocFilter() {
    const prev = state.attachmentDocIdFilter;
    els.attachmentDocFilter.replaceChildren();
    const allOpt = document.createElement('option');
    allOpt.value = '';
    allOpt.textContent = `所有檔案（${state.projectDocs.length}）`;
    els.attachmentDocFilter.appendChild(allOpt);

    state.projectDocs.forEach((doc) => {
      const opt = document.createElement('option');
      opt.value = doc.documentId;
      opt.textContent = doc.sourceName || doc.documentId;
      els.attachmentDocFilter.appendChild(opt);
    });
    if (prev && state.projectDocs.some((d) => d.documentId === prev)) {
      els.attachmentDocFilter.value = prev;
    } else {
      state.attachmentDocIdFilter = '';
      els.attachmentDocFilter.value = '';
    }
  }

  /** 渲染「檔案清單」橫向卡片列。 */
  function renderFileStrip() {
    els.fileListStrip.replaceChildren();
    if (state.projectDocs.length === 0) {
      const empty = document.createElement('div');
      empty.className = 'strip-empty';
      empty.textContent = '此專案尚無已存入的檔案';
      els.fileListStrip.appendChild(empty);
      return;
    }
    state.projectDocs.forEach((doc) => {
      const card = document.createElement('button');
      card.type = 'button';
      card.className = 'strip-card' + (doc.documentId === state.currentDocId ? ' active' : '');

      const title = document.createElement('div');
      title.className = 'strip-card-title';
      title.textContent = `📄 ${doc.sourceName || doc.documentId}`;
      title.title = doc.sourceName || doc.documentId;

      const meta = document.createElement('div');
      meta.className = 'strip-card-meta';
      const dot = document.createElement('span');
      dot.className = 'status-dot'
        + (doc.taskStatus === 'PARSED' ? '' : doc.taskStatus === 'FAILED' ? ' err' : ' warn');
      meta.appendChild(dot);

      const pageText = doc.pageCount != null ? `${doc.pageCount} 頁` : (doc.taskStatus || '處理中');
      const tblText = doc.tableCount > 0 ? ` · ${doc.tableCount} 表` : '';
      meta.append(` ${pageText}${tblText}`);

      card.append(title, meta);
      card.addEventListener('click', () => {
        loadDocument(doc.documentId, { skipProjectSync: true });
      });
      els.fileListStrip.appendChild(card);
    });
  }

  /** 取得套用篩選條件後的附件清單（圖檔 + 表格）。 */
  function getFilteredAttachments() {
    const docFilter = state.attachmentDocIdFilter;
    const typeFilter = state.attachmentTypeFilter;
    const items = [];

    if (typeFilter === 'all' || typeFilter === 'image') {
      state.projectImages.forEach((img) => {
        if (docFilter && img.documentId !== docFilter) return;
        items.push({
          kind: 'image',
          key: `img:${img.documentId}:${img.fileName}`,
          title: img.caption || `圖片（${img.fileName}）`,
          subtitle: `${img.sourceName} · 第 ${img.pageNo} 頁`,
          data: img,
        });
      });
    }

    if (typeFilter === 'all' || typeFilter === 'table') {
      state.projectTables.forEach((tbl) => {
        if (docFilter && tbl.documentId !== docFilter) return;
        items.push({
          kind: 'table',
          key: `tbl:${tbl.id}`,
          title: tbl.title || `表格 #${tbl.ordinal + 1}`,
          subtitle: `${tbl.sourceName} · 第 ${tbl.pageNo} 頁 · ${tbl.factCount} 格`,
          needsReview: tbl.needsReview,
          data: tbl,
        });
      });
      state.projectRawTables.forEach((rt, idx) => {
        if (docFilter && rt.documentId !== docFilter) return;
        items.push({
          kind: 'raw-table',
          key: `rawtbl:${rt.documentId}:${rt.pageNo}:${rt.blockId}`,
          title: rt.caption || `表格（第 ${rt.pageNo} 頁 #${idx + 1}）`,
          subtitle: `${rt.sourceName} · 第 ${rt.pageNo} 頁 · ${rt.numRows}×${rt.numCols}`,
          needsReview: false,
          data: rt,
        });
      });
    }
    return items;
  }

  /** 渲染「附件清單」橫向卡片列。 */
  function renderAttachmentStrip() {
    els.attachmentListStrip.replaceChildren();
    const items = getFilteredAttachments();
    if (items.length === 0) {
      const empty = document.createElement('div');
      empty.className = 'strip-empty';
      empty.textContent = '沒有符合篩選條件的附件（圖檔或表格）';
      els.attachmentListStrip.appendChild(empty);
      return;
    }
    items.forEach((item) => {
      const card = document.createElement('button');
      card.type = 'button';
      card.className = 'strip-card' + (item.key === state.activeAttachmentKey ? ' active' : '');

      const title = document.createElement('div');
      title.className = 'strip-card-title';
      const icon = item.kind === 'image' ? '🖼️ ' : '📊 ';
      title.textContent = icon + item.title;
      title.title = item.title;

      const meta = document.createElement('div');
      meta.className = 'strip-card-meta';
      if (item.kind === 'table' && item.needsReview) {
        const dot = document.createElement('span');
        dot.className = 'status-dot warn';
        dot.title = '待人工確認';
        meta.appendChild(dot);
      }
      meta.append(item.subtitle);

      card.append(title, meta);
      card.addEventListener('click', () => {
        state.activeAttachmentKey = item.key;
        renderAttachmentStrip();
        if (item.kind === 'image') {
          showImageAttachment(item.data);
        } else if (item.kind === 'raw-table') {
          showRawTableAttachment(item.data);
        } else {
          loadAndShowTableAttachment(item.data.id);
        }
      });
      els.attachmentListStrip.appendChild(card);
    });
  }

  /** 自動開啟篩選清單中的第一個附件。 */
  function openFirstAvailableAttachment() {
    const items = getFilteredAttachments();
    if (items.length === 0) return;
    const first = items[0];
    state.activeAttachmentKey = first.key;
    renderAttachmentStrip();
    if (first.kind === 'image') {
      showImageAttachment(first.data);
    } else if (first.kind === 'raw-table') {
      showRawTableAttachment(first.data);
    } else {
      loadAndShowTableAttachment(first.data.id);
    }
  }

  // ---------- 附件檢視：圖檔 ----------

  /** 在右側主區域顯示點選的圖檔附件。 */
  function showImageAttachment(img) {
    els.status.hidden = true;
    els.frame.hidden = true;
    els.raw.hidden = true;
    els.tableViewer.hidden = true;
    els.imageViewer.hidden = false;

    const titleText = img.caption || `圖片 ${img.fileName}`;
    els.docTitle.textContent = `${titleText}（${img.sourceName}）`;
    els.imgViewTitle.textContent = titleText;
    els.imgViewSub.textContent = `來源檔案：${img.sourceName} ｜ 第 ${img.pageNo} 頁 ｜ 檔名：${img.fileName}`
      + (img.pictureClass ? ` ｜ 類型：${img.pictureClass}` : '');
    els.imgViewTarget.src = img.imageUrl;
    els.imgViewTarget.alt = titleText;

    els.imgViewDetails.replaceChildren();
    if (img.caption) {
      const capBox = document.createElement('div');
      capBox.className = 'detail-box';
      const st = document.createElement('strong');
      st.textContent = '圖說（Caption）';
      capBox.append(st, document.createTextNode(img.caption));
      els.imgViewDetails.appendChild(capBox);
    }
    if (Array.isArray(img.innerTexts) && img.innerTexts.length > 0) {
      const txtBox = document.createElement('div');
      txtBox.className = 'detail-box';
      const st = document.createElement('strong');
      st.textContent = `圖內辨識文字（共 ${img.innerTexts.length} 項）`;
      txtBox.append(st, document.createTextNode(img.innerTexts.join(' 、 ')));
      els.imgViewDetails.appendChild(txtBox);
    }

    els.imgOpenDocBtn.onclick = () => {
      switchWorkspaceTab('files');
      loadDocument(img.documentId, { skipProjectSync: true });
    };
    els.imgZoomBtn.onclick = () => openLightbox(img.imageUrl, titleText);
    els.imgViewTarget.onclick = () => openLightbox(img.imageUrl, titleText);
  }

  // ---------- 附件檢視：表格內容與資料修正 ----------

  /** 載入並顯示單一表格的完整資料與修正介面。 */
  async function loadAndShowTableAttachment(tableId) {
    els.status.hidden = true;
    els.frame.hidden = true;
    els.raw.hidden = true;
    els.imageViewer.hidden = true;
    els.tableViewer.hidden = false;
    els.tblSaveBanner.hidden = true;

    try {
      const res = await fetch(`/api/v1/tables/${encodeURIComponent(tableId)}`);
      if (!res.ok) {
        throw new Error(`HTTP ${res.status}`);
      }
      const data = await res.json();
      state.currentTableFull = data;
      renderTableEditor(data);
    } catch (err) {
      els.tblSaveBanner.hidden = false;
      els.tblSaveBanner.className = 'table-save-banner error';
      els.tblSaveBanner.textContent = `載入表格失敗：${err.message}`;
    }
  }

  /** 顯示未入庫的原始二維表格（例如預設專案中的表格），同樣支援點兩下 inline edit。 */
  function showRawTableAttachment(rt) {
    els.status.hidden = true;
    els.frame.hidden = true;
    els.raw.hidden = true;
    els.imageViewer.hidden = true;
    els.tableViewer.hidden = false;
    els.tblSaveBanner.hidden = true;

    const syntheticData = {
      isRawOnly: true,
      table: {
        id: null,
        documentId: rt.documentId,
        sourceName: rt.sourceName,
        ordinal: 0,
        pageNo: rt.pageNo,
        blockId: rt.blockId,
        title: rt.caption || `表格（第 ${rt.pageNo} 頁）`,
        unit: '',
        tableType: '',
        categoryCode: '',
        headerRows: 1,
        labelCols: 1,
        needsReview: false,
        issues: [],
        alignIssues: [],
      },
      rawTable: rt,
      facts: [],
    };
    state.currentTableFull = syntheticData;
    renderTableEditor(syntheticData);
  }

  /** 將載入的表格詮釋資料、原始二維網格與結構化事實渲染至編輯器（二維網格支援點兩下 inline edit）。 */
  function renderTableEditor(data) {
    const tbl = data.table;
    const rawTable = data.rawTable;
    const facts = Array.isArray(data.facts) ? data.facts : [];
    state.gridModified = false;

    const heading = tbl.title || `表格 #${(tbl.ordinal || 0) + 1}`;
    els.docTitle.textContent = `${heading}（${tbl.sourceName}）`;
    els.tblViewHeading.textContent = heading;
    els.tblViewSub.textContent = `來源檔案：${tbl.sourceName} ｜ 第 ${tbl.pageNo} 頁 ｜ 區塊：${tbl.blockId}`
      + (data.isRawOnly ? ' ｜ 原始表格（點兩下儲存格即可修改）' : ` ｜ 事實數：${facts.length} 筆`);

    els.tblTitleInput.value = tbl.title || '';
    els.tblUnitInput.value = tbl.unit || '';
    els.tblTypeInput.value = tbl.tableType || '';
    els.tblCategoryInput.value = tbl.categoryCode || '';
    els.tblNeedsReviewInput.checked = Boolean(tbl.needsReview);

    // 顯示表格與對齊問題提示
    const allIssues = [...(tbl.issues || []), ...(tbl.alignIssues || [])];
    if (allIssues.length > 0) {
      els.tblIssuesBox.hidden = false;
      els.tblIssuesBox.textContent = `⚠️ 系統檢核提示：${allIssues.join('；')}`;
    } else {
      els.tblIssuesBox.hidden = true;
    }

    // 渲染原始二維表格（每個儲存格支援點兩下 dblclick 直接 inline edit）
    els.rawGridContainer.replaceChildren();
    if (rawTable && Array.isArray(rawTable.grid) && rawTable.grid.length > 0) {
      els.rawGridDetails.hidden = false;
      els.rawGridDetails.open = true;
      const gridTable = document.createElement('table');
      gridTable.className = 'raw-grid-table';
      const tbody = document.createElement('tbody');
      rawTable.grid.forEach((row, rIdx) => {
        const tr = document.createElement('tr');
        row.forEach((cellText, cIdx) => {
          const cellEl = rIdx < (tbl.headerRows || 1) ? document.createElement('th') : document.createElement('td');
          cellEl.textContent = cellText || '';
          cellEl.dataset.row = String(rIdx);
          cellEl.dataset.col = String(cIdx);
          cellEl.title = `列 ${rIdx}, 欄 ${cIdx}（點兩下直接編輯）`;
          bindGridCellInlineEdit(cellEl, rIdx, cIdx);
          tr.appendChild(cellEl);
        });
        tbody.appendChild(tr);
      });
      gridTable.appendChild(tbody);
      els.rawGridContainer.appendChild(gridTable);
    } else {
      els.rawGridDetails.hidden = true;
    }

    // 渲染可編輯的結構化事實明細列
    els.factsEditorBody.replaceChildren();
    facts.forEach((f) => {
      els.factsEditorBody.appendChild(createFactEditorRow(f));
    });
    updateFactsCountLabel();

    els.tblOpenDocBtn.onclick = () => {
      switchWorkspaceTab('files');
      loadDocument(tbl.documentId, { skipProjectSync: true });
    };
  }

  /**
   * 為二維表格的單一儲存格（<th> / <td>）綁定「點兩下（dblclick）」直接 inline edit 功能。
   * 按 Enter 或移開焦點即完成修改，按 Esc 取消；同時自動同步對應列號與欄號的結構化事實明細。
   */
  function bindGridCellInlineEdit(cellEl, rIdx, cIdx) {
    cellEl.addEventListener('dblclick', (e) => {
      e.stopPropagation();
      if (cellEl.querySelector('input')) return;
      const prevText = cellEl.textContent || '';
      const input = document.createElement('input');
      input.type = 'text';
      input.className = 'inline-cell-input';
      input.value = prevText;
      cellEl.textContent = '';
      cellEl.appendChild(input);
      input.focus();
      input.select();

      let finished = false;
      const finish = (commit) => {
        if (finished) return;
        finished = true;
        const nextText = commit ? input.value.trim() : prevText;
        cellEl.textContent = nextText;
        if (commit && nextText !== prevText) {
          cellEl.classList.add('cell-dirty');
          state.gridModified = true;
          if (
            state.currentTableFull &&
            state.currentTableFull.rawTable &&
            Array.isArray(state.currentTableFull.rawTable.grid) &&
            state.currentTableFull.rawTable.grid[rIdx]
          ) {
            state.currentTableFull.rawTable.grid[rIdx][cIdx] = nextText;
          }
          // 若結構化事實明細中有完全對應 rowNo 與 colNo 的儲存格，一併同步更新其原始文字與數值
          syncFactRowFromGridCell(rIdx, cIdx, nextText);
        }
      };

      input.addEventListener('keydown', (ke) => {
        if (ke.key === 'Enter') {
          ke.preventDefault();
          finish(true);
        } else if (ke.key === 'Escape') {
          ke.preventDefault();
          finish(false);
        }
      });
      input.addEventListener('blur', () => finish(true));
    });
  }

  /** 當使用者在二維表格修改某格（rIdx, cIdx）時，同步更新下方結構化事實明細中對應 rowNo / colNo 的列。 */
  function syncFactRowFromGridCell(rIdx, cIdx, newText) {
    const rows = Array.from(els.factsEditorBody.querySelectorAll('tr'));
    rows.forEach((tr) => {
      const rNo = parseInt(tr.querySelector('.f-row-no').value, 10);
      const cNo = parseInt(tr.querySelector('.f-col-no').value, 10);
      if (rNo === rIdx && cNo === cIdx) {
        tr.querySelector('.f-raw').value = newText;
        const cleaned = newText.replace(/[,\s]/g, '');
        if (cleaned !== '' && !Number.isNaN(Number(cleaned))) {
          tr.querySelector('.f-value').value = String(Number(cleaned));
        }
      }
    });
  }

  /** 建立單一筆可編輯的事實明細列（<tr>）。 */
  function createFactEditorRow(fact) {
    const tr = document.createElement('tr');
    if (fact.valid === false) {
      tr.classList.add('invalid-row');
    }

    // 列號
    const tdRow = document.createElement('td');
    const rowInput = document.createElement('input');
    rowInput.type = 'number';
    rowInput.min = '0';
    rowInput.className = 'f-row-no';
    rowInput.value = fact.rowNo != null ? String(fact.rowNo) : '0';
    tdRow.appendChild(rowInput);

    // 欄號
    const tdCol = document.createElement('td');
    const colInput = document.createElement('input');
    colInput.type = 'number';
    colInput.min = '0';
    colInput.className = 'f-col-no';
    colInput.value = fact.colNo != null ? String(fact.colNo) : '0';
    tdCol.appendChild(colInput);

    // 列標籤路徑（以 / 分隔）
    const tdRowLabels = document.createElement('td');
    const rowLabelsInput = document.createElement('input');
    rowLabelsInput.type = 'text';
    rowLabelsInput.className = 'f-row-labels';
    rowLabelsInput.value = Array.isArray(fact.rowLabels) ? fact.rowLabels.join(' / ') : '';
    rowLabelsInput.placeholder = '例如：性別 / 男性';
    tdRowLabels.appendChild(rowLabelsInput);

    // 欄標籤路徑（以 / 分隔）
    const tdColLabels = document.createElement('td');
    const colLabelsInput = document.createElement('input');
    colLabelsInput.type = 'text';
    colLabelsInput.className = 'f-col-labels';
    colLabelsInput.value = Array.isArray(fact.colLabels) ? fact.colLabels.join(' / ') : '';
    colLabelsInput.placeholder = '例如：114年 / 就業人數';
    tdColLabels.appendChild(colLabelsInput);

    // 期間
    const tdPeriod = document.createElement('td');
    const periodInput = document.createElement('input');
    periodInput.type = 'text';
    periodInput.className = 'f-period';
    periodInput.value = fact.period || '';
    periodInput.placeholder = 'YYYY 或 YYYY-MM';
    tdPeriod.appendChild(periodInput);

    // 單位
    const tdUnit = document.createElement('td');
    const unitInput = document.createElement('input');
    unitInput.type = 'text';
    unitInput.className = 'f-unit';
    unitInput.value = fact.unit || '';
    tdUnit.appendChild(unitInput);

    // 原始文字
    const tdRaw = document.createElement('td');
    const rawInput = document.createElement('input');
    rawInput.type = 'text';
    rawInput.className = 'f-raw';
    rawInput.value = fact.raw != null ? String(fact.raw) : '';
    tdRaw.appendChild(rawInput);

    // 數值
    const tdVal = document.createElement('td');
    const valInput = document.createElement('input');
    valInput.type = 'text';
    valInput.className = 'f-value';
    valInput.value = fact.value != null ? String(fact.value) : '';
    valInput.placeholder = '自動解析或手填';
    tdVal.appendChild(valInput);

    // 對齊結果（唯讀顯示：儲存後自動重算）
    const tdAlign = document.createElement('td');
    tdAlign.className = 'align-info-cell';
    const dimPairs = fact.dimensions ? Object.entries(fact.dimensions).map(([k, v]) => `${k}:${v}`).join(', ') : '';
    const stdStr = fact.stdValue != null ? `${fact.stdValue}${fact.stdUnit ? ' ' + fact.stdUnit : ''}` : '';
    const alignSummary = [fact.indicator, dimPairs, stdStr].filter(Boolean).join(' | ') || '—';
    tdAlign.textContent = alignSummary;
    tdAlign.title = alignSummary + (fact.issue ? `（問題：${fact.issue}）` : '');

    // 有效勾選
    const tdValid = document.createElement('td');
    tdValid.style.textAlign = 'center';
    const validInput = document.createElement('input');
    validInput.type = 'checkbox';
    validInput.className = 'f-valid';
    validInput.checked = fact.valid !== false;
    validInput.addEventListener('change', () => {
      tr.classList.toggle('invalid-row', !validInput.checked);
    });
    tdValid.appendChild(validInput);

    // 刪除按鈕
    const tdAction = document.createElement('td');
    tdAction.style.textAlign = 'center';
    const delBtn = document.createElement('button');
    delBtn.type = 'button';
    delBtn.className = 'del-row-btn';
    delBtn.textContent = '刪除';
    delBtn.addEventListener('click', () => {
      tr.remove();
      updateFactsCountLabel();
    });
    tdAction.appendChild(delBtn);

    tr.append(tdRow, tdCol, tdRowLabels, tdColLabels, tdPeriod, tdUnit, tdRaw, tdVal, tdAlign, tdValid, tdAction);
    return tr;
  }

  /** 更新事實筆數統計標籤。 */
  function updateFactsCountLabel() {
    const count = els.factsEditorBody.querySelectorAll('tr').length;
    els.factsSummaryCount.textContent = `共 ${count} 筆事實`;
  }

  /** 儲存使用者修正後的表格詮釋資料、二維網格（inline edit）與事實明細。 */
  async function saveCurrentTableEdits() {
    if (!state.currentTableFull || !state.currentTableFull.table) return;
    const tbl = state.currentTableFull.table;
    els.tblSaveBtn.disabled = true;
    els.tblSaveBanner.hidden = true;

    try {
      // 收集目前二維表格（raw-grid-table）上的最新儲存格內容
      const gridTable = els.rawGridContainer.querySelector('table.raw-grid-table');
      const currentGrid = gridTable
        ? Array.from(gridTable.querySelectorAll('tr')).map((tr) =>
            Array.from(tr.querySelectorAll('th, td')).map((cell) => {
              const activeInput = cell.querySelector('input');
              return activeInput ? activeInput.value.trim() : (cell.textContent || '').trim();
            })
          )
        : null;

      // 情況 A：未入庫的原始表格（例如預設專案）→ 呼叫 PUT /api/v1/documents/{docId}/raw-tables
      if (state.currentTableFull.isRawOnly) {
        const res = await fetch(`/api/v1/documents/${encodeURIComponent(tbl.documentId)}/raw-tables`, {
          method: 'PUT',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({
            pageNo: tbl.pageNo,
            blockId: tbl.blockId,
            caption: els.tblTitleInput.value.trim(),
            grid: currentGrid,
          }),
        });
        if (!res.ok) {
          const errText = await res.text();
          throw new Error(`HTTP ${res.status} ${errText}`);
        }
        const updatedRaw = await res.json();
        state.currentTableFull.rawTable = updatedRaw;
        state.currentTableFull.table.title = updatedRaw.caption || els.tblTitleInput.value.trim();
        renderTableEditor(state.currentTableFull);

        els.tblSaveBanner.hidden = false;
        els.tblSaveBanner.className = 'table-save-banner';
        els.tblSaveBanner.textContent = '✅ 表格儲存格已成功修正並寫回文件解析結果！';
        return;
      }

      // 情況 B：已入庫的統計表（doc_table + table_fact）
      const tableId = tbl.id;
      const rows = Array.from(els.factsEditorBody.querySelectorAll('tr'));
      const factsPayload = rows.map((tr) => {
        const rowNo = parseInt(tr.querySelector('.f-row-no').value, 10) || 0;
        const colNo = parseInt(tr.querySelector('.f-col-no').value, 10) || 0;
        const rowLabels = tr.querySelector('.f-row-labels').value
          .split('/')
          .map((s) => s.trim())
          .filter(Boolean);
        const colLabels = tr.querySelector('.f-col-labels').value
          .split('/')
          .map((s) => s.trim())
          .filter(Boolean);
        const period = tr.querySelector('.f-period').value.trim() || null;
        const unit = tr.querySelector('.f-unit').value.trim() || null;
        const raw = tr.querySelector('.f-raw').value.trim();
        const valStr = tr.querySelector('.f-value').value.trim().replace(/,/g, '');
        let value = null;
        if (valStr !== '' && !Number.isNaN(Number(valStr))) {
          value = Number(valStr);
        }
        const valid = tr.querySelector('.f-valid').checked;
        return {
          rowNo,
          colNo,
          rowLabels,
          colLabels,
          period,
          unit,
          raw,
          value,
          valid,
          issue: null,
        };
      });

      // 若使用者直接雙擊二維表格做了修改，傳送 grid 並讓後端自動由新二維表格重新正規化 facts（除非使用者有展開進階明細手動編輯列）
      const useGridRecalc = state.gridModified && currentGrid && !els.factsDetailsPanel?.open;

      const payload = {
        title: els.tblTitleInput.value.trim(),
        unit: els.tblUnitInput.value.trim(),
        tableType: els.tblTypeInput.value.trim(),
        categoryCode: els.tblCategoryInput.value.trim(),
        needsReview: els.tblNeedsReviewInput.checked,
        grid: currentGrid,
        facts: useGridRecalc ? null : factsPayload,
      };

      const res = await fetch(`/api/v1/tables/${encodeURIComponent(tableId)}`, {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(payload),
      });
      if (!res.ok) {
        const errText = await res.text();
        throw new Error(`HTTP ${res.status} ${errText}`);
      }
      const updated = await res.json();
      state.currentTableFull = updated;
      renderTableEditor(updated);

      // 同步更新專案附件清單上的表格摘要
      if (state.currentProjectId) {
        const idx = state.projectTables.findIndex((t) => t.id === tableId);
        if (idx >= 0 && updated.table) {
          state.projectTables[idx] = updated.table;
          renderAttachmentStrip();
        }
      }

      els.tblSaveBanner.hidden = false;
      els.tblSaveBanner.className = 'table-save-banner';
      els.tblSaveBanner.textContent = '✅ 表格資料已成功儲存，並已完成維度與標準單位重新對齊！';
    } catch (err) {
      els.tblSaveBanner.hidden = false;
      els.tblSaveBanner.className = 'table-save-banner error';
      els.tblSaveBanner.textContent = `❌ 儲存失敗：${err.message}`;
    } finally {
      els.tblSaveBtn.disabled = false;
    }
  }

  // ---------- 載入文件來源 ----------

  /** 載入已解析的文件（摘要 + Markdown）。 */
  /** 找出包含這份文件（文件 id 或解析結果 id）的專案並選取它；找不到就維持未選。 */
  async function syncProjectOf(id) {
    const res = await fetch('/api/v1/projects');
    if (!res.ok) return;
    for (const p of await res.json()) {
      const docs = await fetch(`/api/v1/projects/${encodeURIComponent(p.id)}/documents`);
      if (!docs.ok) continue;
      const list = await docs.json();
      if (list.some((d) => d.documentId === id || d.parsedDocumentId === id)) {
        await selectProject(p.id);
        return;
      }
    }
  }

  async function loadDocument(id, options = { skipProjectSync: false }) {
    if (!UUID_RE.test(id)) {
      setStatus('網址參數 doc 不是合法的解析結果 id。', true);
      return;
    }
    state.currentDocId = id;
    renderFileStrip();
    setStatus('載入中…');
    try {
      const base = `/api/v1/documents/${encodeURIComponent(id)}`;
      const [summaryRes, mdRes] = await Promise.all([fetch(base), fetch(`${base}/markdown`)]);
      if (!summaryRes.ok || !mdRes.ok) {
        setStatus(`找不到解析結果（HTTP ${summaryRes.ok ? mdRes.status : summaryRes.status}）。`, true);
        return;
      }
      const summary = await summaryRes.json();
      // 從網址直接開文件（例如新版介面的「開原檔」）時，選取它所屬的專案，檔案清單與附件清單才有資料。
      // 文件 API 不回專案（解析結果跨專案共用），所以逐一比對各專案的文件清單；從清單點進來的（skipProjectSync）不必找。
      if (!options.skipProjectSync && !state.currentProjectId) {
        syncProjectOf(id).catch(() => {});
      }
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

      // 更新網址列 ?doc= 參數（方便重新整理或分享連結）
      const url = new URL(window.location.href);
      if (url.searchParams.get('doc') !== id) {
        url.searchParams.set('doc', id);
        window.history.replaceState({}, '', url.toString());
      }

      render();
    } catch (err) {
      setStatus(`載入失敗：${err.message}`, true);
    }
  }

  /** 顯示本機檔案或貼上的內容。 */
  function showLocal(text, type, name, sourceLabel) {
    state.currentDocId = null;
    renderFileStrip();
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

  // ---------- 互動事件綁定 ----------

  els.tabFilesBtn.addEventListener('click', () => switchWorkspaceTab('files'));
  els.tabAttachmentsBtn.addEventListener('click', () => switchWorkspaceTab('attachments'));
  els.refreshProjectsBtn.addEventListener('click', () => loadProjects(state.currentProjectId));

  // 附件類型篩選按鈕（全部 / 圖檔 / 表格）
  document.querySelectorAll('.filter-chip').forEach((chip) => {
    chip.addEventListener('click', () => {
      document.querySelectorAll('.filter-chip').forEach((c) => c.classList.remove('active'));
      chip.classList.add('active');
      state.attachmentTypeFilter = chip.getAttribute('data-filter') || 'all';
      renderAttachmentStrip();
    });
  });

  // 附件依檔案篩選
  els.attachmentDocFilter.addEventListener('change', () => {
    state.attachmentDocIdFilter = els.attachmentDocFilter.value;
    renderAttachmentStrip();
  });

  // 新增一列空白事實儲存格
  els.tblAddFactRowBtn.addEventListener('click', () => {
    const newRow = createFactEditorRow({
      rowNo: els.factsEditorBody.querySelectorAll('tr').length,
      colNo: 0,
      rowLabels: [],
      colLabels: [],
      period: '',
      unit: els.tblUnitInput.value.trim(),
      raw: '',
      value: null,
      valid: true,
    });
    els.factsEditorBody.appendChild(newRow);
    updateFactsCountLabel();
    newRow.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
  });

  // 儲存表格修正
  els.tblSaveBtn.addEventListener('click', saveCurrentTableEdits);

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

  // ---------- 啟動初始化 ----------

  const docId = new URLSearchParams(window.location.search).get('doc');
  if (docId) {
    loadDocument(docId.trim());
  }
  loadProjects();
})();
