import { motion, type Transition } from 'framer-motion'
import type { ReactNode } from 'react'

/**
 * 處理過程的具象場景（SVG，viewBox 480×220，配合舞台左欄約 580×264 的大小）。
 * 由宣傳影片（docs/video/promo/template.html）的場景移植：文件裂成小塊變向量、表格一列列進資料庫……
 * 顏色一律用 CSS 變數（index.css 的 --scene-*、--primary、--card…），日間、夜間主題都看得清楚；不寫死色碼。
 * 數字用真實資料（頁數、塊數、表數、事實筆數…），沒有的資料畫成不帶數字的示意形狀。
 * 執行中循環播放，完成時播一次停在結果。
 */

/** 主題色（CSS 變數）。framer-motion 不能在 var() 之間補間顏色，所以顏色不做動畫，只動位置、大小、透明度。 */
export const C = {
  primary: 'var(--primary)',
  accent: 'var(--scene-accent)',
  warn: 'var(--scene-warn)',
  ok: 'var(--scene-ok)',
  alt: 'var(--scene-alt)',
  bad: 'var(--scene-bad)',
  card: 'var(--card)',
  border: 'var(--border)',
  muted: 'var(--muted-foreground)',
  fg: 'var(--foreground)',
} as const

/** 循環（執行中）或播一次（完成）的轉場。 */
export function loop(running: boolean, duration: number, delay = 0): Transition {
  return running ? { duration, delay, repeat: Infinity, repeatDelay: 0.8, ease: 'easeInOut' } : { duration, delay, ease: 'easeOut' }
}

/** 場景外框。 */
export function Stage({ children, label }: { children: ReactNode; label: string }) {
  return (
    <svg viewBox="0 0 480 220" className="h-full max-h-64 w-full" role="img" aria-label={label}>
      {children}
    </svg>
  )
}

/** 文字（預設前景色、置中）。 */
export function T({ x, y, children, size = 13, fill = C.fg, anchor = 'middle', weight = 600 }: {
  x: number; y: number; children: ReactNode; size?: number; fill?: string; anchor?: 'start' | 'middle' | 'end'; weight?: number
}) {
  return <text x={x} y={y} fontSize={size} fill={fill} textAnchor={anchor} fontWeight={weight}>{children}</text>
}

/** 一頁文件（含摺角與文字列）。 */
export function Page({ x, y, w = 70, h = 92, lines = 5 }: { x: number; y: number; w?: number; h?: number; lines?: number }) {
  return (
    <g>
      <path d={`M${x} ${y} h${w - 14} l14 14 v${h - 14} h${-w} z`} fill={C.card} stroke={C.muted} strokeWidth={1.5} />
      {Array.from({ length: lines }, (_, i) => (
        <rect key={i} x={x + 9} y={y + 20 + i * ((h - 30) / lines)} width={(w - 18) * (i % 3 === 2 ? 0.6 : 1)} height={4} rx={2} fill={C.muted} opacity={0.55} />
      ))}
    </g>
  )
}

/** 資料庫圓柱。 */
export function Db({ cx, cy, r = 42, h = 54, label }: { cx: number; cy: number; r?: number; h?: number; label?: ReactNode }) {
  return (
    <g>
      <path d={`M${cx - r} ${cy} v${h} a${r} ${r * 0.28} 0 0 0 ${2 * r} 0 v${-h}`} fill={C.primary} fillOpacity={0.12} stroke={C.primary} strokeWidth={1.5} />
      <ellipse cx={cx} cy={cy} rx={r} ry={r * 0.28} fill={C.primary} fillOpacity={0.3} stroke={C.primary} strokeWidth={1.5} />
      {label && <T x={cx} y={cy + h + r * 0.28 + 18} size={12} fill={C.muted}>{label}</T>}
    </g>
  )
}

/** 上傳：PDF 落進物件儲存，浮出雜湊。 */
export function UploadScene({ running }: { running: boolean }) {
  return (
    <Stage label="上傳到物件儲存">
      <rect x={290} y={110} width={150} height={80} rx={12} fill={C.primary} fillOpacity={0.1} stroke={C.primary} strokeWidth={1.5} />
      <T x={365} y={130} size={12} fill={C.muted}>物件儲存</T>
      <motion.g initial={{ x: 0, y: 0, scale: 1, opacity: 0 }} animate={{ x: [0, 0, 265, 270], y: [0, 0, 55, 70], scale: [1, 1, 0.45, 0.4], opacity: [0, 1, 1, 1] }}
        transition={{ ...loop(running, 2.2), times: [0, 0.15, 0.75, 1] }} style={{ originX: '75px', originY: '90px' }}>
        <Page x={40} y={45} w={72} h={96} />
        <T x={76} y={125} size={14} fill={C.warn} weight={800}>PDF</T>
      </motion.g>
      <motion.text x={365} y={92} textAnchor="middle" fontSize={12} fill={C.accent} fontFamily="monospace" initial={{ opacity: 0 }} animate={{ opacity: [0, 0, 1] }} transition={{ ...loop(running, 2.2), times: [0, 0.8, 1] }}>
        sha256 指紋：避免重複處理
      </motion.text>
    </Stage>
  )
}

/** 解析：掃描線由上往下，標題、文字、表格、圖片、公式一一被框出來。 */
export function ParseScene({ running, pages }: { running: boolean; pages?: string }) {
  const blocks = [
    { y: 22, h: 14, w: 150, x: 40, k: '標題', c: C.warn },
    { y: 44, h: 22, w: 170, x: 40, k: '文字', c: C.muted },
    { y: 74, h: 54, w: 82, x: 40, k: '表格', c: C.accent },
    { y: 74, h: 54, w: 80, x: 130, k: '圖片', c: C.alt },
    { y: 136, h: 24, w: 170, x: 40, k: '公式', c: C.ok },
    { y: 168, h: 30, w: 170, x: 40, k: '文字', c: C.muted },
  ]
  const tagY = [29, 55, 92, 112, 148, 183]
  return (
    <Stage label="逐頁辨識版面">
      <path d="M30 12 h178 l14 14 v184 h-192 z" fill={C.card} stroke={C.muted} strokeWidth={1.5} />
      {blocks.map((b, i) => {
        const at = (b.y - 12) / 200
        return (
          <g key={i}>
            <rect x={b.x} y={b.y} width={b.w} height={b.h} rx={3} fill={b.c} fillOpacity={0.18} />
            {b.k === '公式' && <T x={b.x + 85} y={b.y + 17} size={12} fill={C.ok} weight={500}>n = Z²·p(1−p) / e²</T>}
            <motion.rect x={b.x - 2} y={b.y - 2} width={b.w + 4} height={b.h + 4} rx={4} fill="none" stroke={b.c} strokeWidth={1.8}
              initial={{ opacity: 0 }} animate={{ opacity: [0, 0, 1, 1] }} transition={{ ...loop(running, 2.6), times: [0, at, at + 0.06, 1] }} />
            <motion.g initial={{ opacity: 0, x: 10 }} animate={{ opacity: [0, 0, 1, 1], x: [10, 10, 0, 0] }} transition={{ ...loop(running, 2.6), times: [0, at, at + 0.08, 1] }}>
              <T x={262} y={tagY[i]} size={13} fill={b.c} anchor="start" weight={700}>← {b.k}</T>
            </motion.g>
          </g>
        )
      })}
      <motion.rect x={26} width={200} height={3} fill={C.accent} initial={{ y: 12 }} animate={{ y: [12, 208] }} transition={loop(running, 2.6)} />
      {pages && <T x={400} y={205} size={12} fill={C.muted}>{pages}</T>}
    </Stage>
  )
}

/** 切塊與向量：整份文件裂成小塊、散開，每塊縮成光點飛進向量空間。 */
export function ChunkScene({ running, chunks }: { running: boolean; chunks: number }) {
  const pieces = Array.from({ length: 16 }, (_, i) => ({ c: i % 4, r: Math.floor(i / 4), i }))
  return (
    <Stage label="切塊並轉成向量">
      <g stroke={C.muted} strokeWidth={1.2} opacity={0.6}>
        <line x1={300} y1={190} x2={460} y2={190} />
        <line x1={300} y1={190} x2={300} y2={30} />
        <line x1={300} y1={190} x2={370} y2={140} strokeDasharray="4 3" />
      </g>
      <T x={380} y={210} size={12} fill={C.muted}>向量空間</T>
      <motion.rect x={40} y={20} width={128} height={160} fill="none" stroke={C.fg} strokeWidth={1.5}
        animate={{ opacity: [1, 1, 0, 0] }} transition={{ ...loop(running, 3), times: [0, 0.2, 0.35, 1] }} />
      {pieces.map(({ c, r, i }) => {
        const x0 = 40 + c * 32
        const y0 = 20 + r * 40
        const sx = x0 + (c - 1.5) * 12
        const sy = y0 + (r - 1.5) * 8
        const tx = 315 + ((i * 37) % 135)
        const ty = 40 + ((i * 53) % 140)
        return (
          <motion.rect key={i} fill={i % 3 ? C.primary : C.accent} stroke={C.card} strokeWidth={1}
            initial={{ x: x0, y: y0, width: 32, height: 40, rx: 0, opacity: 0.45 }}
            animate={{ x: [x0, x0, sx, sx, tx], y: [y0, y0, sy, sy, ty], width: [32, 32, 26, 26, 8], height: [40, 40, 32, 32, 8], rx: [0, 0, 3, 3, 4], opacity: [0.45, 0.45, 0.6, 0.6, 1] }}
            transition={{ ...loop(running, 3, i * 0.03), times: [0, 0.2, 0.45, 0.55, 1] }} />
        )
      })}
      <T x={104} y={205} size={13} fill={C.warn} weight={700}>1 份文件 → {chunks || '…'} 塊</T>
    </Stage>
  )
}

/** 章節摘要：區塊疊成章節，長出摘要卡，打勾表示檢驗忠於原文。 */
export function DigestScene({ running, sections }: { running: boolean; sections?: number }) {
  return (
    <Stage label="章節摘要並檢驗">
      {[0, 1, 2, 3, 4].map((i) => (
        <motion.rect key={i} width={90} height={18} rx={4} fill={C.primary} fillOpacity={0.45}
          initial={{ x: 30 + (i % 2) * 40, y: 20 + i * 38 }} animate={{ x: [30 + (i % 2) * 40, 60, 60], y: [20 + i * 38, 80 + i * 10, 80 + i * 10] }}
          transition={{ ...loop(running, 2.8, i * 0.06), times: [0, 0.35, 1] }} />
      ))}
      <motion.g initial={{ opacity: 0, scale: 0.7 }} animate={{ opacity: [0, 0, 1, 1], scale: [0.7, 0.7, 1, 1] }} transition={{ ...loop(running, 2.8), times: [0, 0.4, 0.55, 1] }} style={{ originX: '300px', originY: '110px' }}>
        <rect x={210} y={40} width={200} height={140} rx={12} fill={C.card} stroke={C.primary} strokeWidth={1.8} />
        <T x={230} y={66} size={15} anchor="start" weight={800}>章節摘要</T>
        {[84, 102, 120, 138].map((y, k) => <rect key={y} x={230} y={y} width={[160, 140, 150, 100][k]} height={6} rx={3} fill={C.muted} opacity={0.5} />)}
      </motion.g>
      <motion.g initial={{ opacity: 0, scale: 0 }} animate={{ opacity: [0, 0, 1, 1], scale: [0, 0, 1.2, 1] }} transition={{ ...loop(running, 2.8), times: [0, 0.75, 0.88, 1] }} style={{ originX: '410px', originY: '42px' }}>
        <circle cx={410} cy={42} r={20} fill={C.ok} />
        <path d="M400 42 l7 7 l13 -15" stroke={C.card} strokeWidth={4} fill="none" strokeLinecap="round" />
        <T x={410} y={80} size={12} fill={C.ok}>忠於原文</T>
      </motion.g>
      {sections != null && <T x={310} y={205} size={12} fill={C.muted}>{sections} 個章節</T>}
    </Stage>
  )
}

/** 議題歸類：區塊一塊塊飛進不同議題籃子。 */
export function ClassifyScene({ running, chunks }: { running: boolean; chunks?: number }) {
  const bins = [300, 360, 420]
  return (
    <Stage label="區塊歸到議題">
      {bins.map((x, k) => (
        <g key={x}>
          <path d={`M${x - 24} 140 l6 50 h36 l6 -50`} fill={C.primary} fillOpacity={0.1} stroke={C.primary} strokeWidth={1.5} />
          <T x={x} y={208} size={12} fill={C.muted}>議題 {['A', 'B', 'C'][k]}</T>
        </g>
      ))}
      {Array.from({ length: 9 }, (_, i) => {
        const bin = bins[(i * 2) % 3]
        const x0 = 30 + (i % 3) * 46
        const y0 = 30 + Math.floor(i / 3) * 46
        return (
          <motion.rect key={i} width={34} height={28} rx={4} fill={i % 2 ? C.accent : C.primary} fillOpacity={0.7}
            initial={{ x: x0, y: y0 }} animate={{ x: [x0, x0, bin - 17, bin - 17], y: [y0, y0, 90, 156 - (i % 3) * 9] }}
            transition={{ ...loop(running, 2.8), times: [0, i * 0.06, 0.5 + i * 0.04, 1] }} />
        )
      })}
      {chunks != null && <T x={90} y={205} size={12} fill={C.muted}>{chunks} 塊歸類</T>}
    </Stage>
  )
}

/** 議題摘要：多張摘要卡合併成一份。 */
export function SummaryScene({ running, summaries }: { running: boolean; summaries?: number }) {
  return (
    <Stage label="彙整議題摘要">
      {[0, 1, 2].map((i) => (
        <motion.g key={i} animate={{ x: [0, 0, 240, 240], y: [0, 0, 50 - i * 60, 50 - i * 60], opacity: [1, 1, 0, 0] }} transition={{ ...loop(running, 2.4, i * 0.1), times: [0, 0.2, 0.6, 1] }}>
          <rect x={30} y={20 + i * 64} width={120} height={50} rx={8} fill={C.card} stroke={C.muted} strokeWidth={1.2} />
          <rect x={42} y={36 + i * 64} width={80} height={6} rx={3} fill={C.muted} opacity={0.6} />
          <rect x={42} y={50 + i * 64} width={60} height={6} rx={3} fill={C.muted} opacity={0.4} />
        </motion.g>
      ))}
      <motion.g initial={{ opacity: 0 }} animate={{ opacity: [0, 0, 1, 1] }} transition={{ ...loop(running, 2.4), times: [0, 0.5, 0.7, 1] }}>
        <rect x={250} y={40} width={190} height={150} rx={12} fill={C.card} stroke={C.primary} strokeWidth={2} />
        <T x={270} y={68} size={15} anchor="start" weight={800}>議題摘要</T>
        {[86, 102, 118, 134, 150].map((y, k) => <rect key={y} x={270} y={y} width={[140, 120, 135, 100, 120][k]} height={6} rx={3} fill={C.muted} opacity={0.5} />)}
      </motion.g>
      {summaries != null && <T x={345} y={210} size={12} fill={C.muted}>{summaries} 篇</T>}
    </Stage>
  )
}

/** 表格入庫：表格一列列抽出、縮小，落進資料庫；旁邊浮出「指標／年度／數值」事實標籤與加總核對。 */
export function TableScene({ running, tables, facts }: { running: boolean; tables?: number; facts: number }) {
  return (
    <Stage label="表格拆成事實入庫">
      <rect x={20} y={24} width={200} height={26} fill={C.accent} fillOpacity={0.3} />
      <T x={32} y={42} size={12} anchor="start">指標｜年度 A｜年度 B</T>
      {[0, 1, 2, 3].map((r) => (
        <motion.g key={r} animate={{ x: [0, 0, 180, 255], y: [0, 0, 20 - r * 26, 60 - r * 34], scale: [1, 1, 0.6, 0.3], opacity: [1, 1, 1, 0] }}
          transition={{ ...loop(running, 2.8, r * 0.3), times: [0, 0.15, 0.6, 1] }} style={{ originX: '120px', originY: `${66 + r * 30}px` }}>
          <rect x={20} y={54 + r * 30} width={200} height={26} fill={C.card} stroke={C.border} strokeWidth={1.2} />
          {[0, 1, 2].map((k) => <rect key={k} x={30 + k * 66} y={63 + r * 30} width={k ? 30 : 46} height={7} rx={3} fill={k ? C.warn : C.muted} opacity={0.7} />)}
        </motion.g>
      ))}
      <Db cx={380} cy={90} r={52} h={70} label="table_fact" />
      {['指標', '年度', '數值'].map((t, k) => (
        <motion.g key={t} initial={{ opacity: 0 }} animate={{ opacity: [0, 0, 1, 1], y: [-10, -10, 0, 0] }} transition={{ ...loop(running, 2.8), times: [0, 0.55 + k * 0.08, 0.7 + k * 0.08, 1] }}>
          <rect x={300 + k * 54} y={24} width={48} height={22} rx={11} fill={C.warn} fillOpacity={0.18} stroke={C.warn} strokeWidth={1} />
          <T x={324 + k * 54} y={39} size={11} fill={C.warn}>{t}</T>
        </motion.g>
      ))}
      <motion.g initial={{ opacity: 0 }} animate={{ opacity: [0, 0, 1] }} transition={{ ...loop(running, 2.8), times: [0, 0.85, 1] }}>
        <T x={120} y={190} size={13} fill={C.ok} weight={700}>✓ 加總核對</T>
      </motion.g>
      <T x={380} y={208} size={12} fill={C.muted}>{tables != null ? `${tables} 表・` : ''}{facts || '…'} 筆事實</T>
    </Stage>
  )
}

/** 跨文件對齊：不同文件的表格滑到同一個種類欄位，欄位對齊線亮起。 */
export function AlignScene({ running, categorized }: { running: boolean; categorized?: number }) {
  return (
    <Stage label="跨文件表格對齊">
      <rect x={250} y={20} width={210} height={180} rx={12} fill={C.ok} fillOpacity={0.06} stroke={C.ok} strokeDasharray="5 4" strokeWidth={1.5} />
      <T x={355} y={42} size={13} fill={C.ok} weight={700}>同一種類</T>
      {[0, 1].map((i) => (
        <motion.g key={i} animate={{ x: [0, 0, 240, 240], y: [0, 0, i === 0 ? 30 : -20, i === 0 ? 30 : -20] }} transition={{ ...loop(running, 2.6, i * 0.3), times: [0, 0.2, 0.7, 1] }}>
          <rect x={20} y={24 + i * 96} width={180} height={64} rx={8} fill={C.card} stroke={C.muted} strokeWidth={1.2} />
          <T x={30} y={44 + i * 96} size={12} anchor="start">{i === 0 ? '文件甲・表 3' : '文件乙・表 8'}</T>
          {[0, 1, 2].map((k) => <rect key={k} x={30 + k * 56} y={54 + i * 96} width={48} height={24} rx={4} fill={C.accent} fillOpacity={0.3} />)}
        </motion.g>
      ))}
      {[0, 1, 2].map((k) => (
        <motion.line key={k} x1={294 + k * 56} x2={294 + k * 56} y1={60} y2={190} stroke={C.ok} strokeWidth={1.5} strokeDasharray="3 3"
          initial={{ opacity: 0 }} animate={{ opacity: [0, 0, 0.9, 0.9] }} transition={{ ...loop(running, 2.6), times: [0, 0.72, 0.85, 1] }} />
      ))}
      {categorized != null && <T x={110} y={210} size={12} fill={C.muted}>{categorized} 表歸類</T>}
    </Stage>
  )
}

/** 檢索：問題落在向量點雲中，雷達圈擴散，最近的點被拉出排成命中清單。 */
export function VectorSearchScene({ running, hits }: { running: boolean; hits: number }) {
  const pts = Array.from({ length: 46 }, (_, i) => ({ x: 20 + ((i * 47) % 280), y: 16 + ((i * 29) % 190) }))
  const q = { x: 160, y: 110 }
  const near = pts.map((p, i) => ({ ...p, i, d: Math.hypot(p.x - q.x, p.y - q.y) })).sort((a, b) => a.d - b.d).slice(0, Math.max(1, Math.min(8, hits || 6)))
  const nearSet = new Set(near.map((n) => n.i))
  return (
    <Stage label="向量相似度檢索">
      {pts.map((p, i) => !nearSet.has(i) && <circle key={i} cx={p.x} cy={p.y} r={3.5} fill={C.primary} opacity={0.35} />)}
      <motion.circle cx={q.x} cy={q.y} fill="none" stroke={C.warn} strokeWidth={1.5} initial={{ r: 0, opacity: 0.9 }} animate={{ r: [0, 80], opacity: [0.9, 0] }} transition={loop(running, 1.6)} />
      <T x={q.x} y={q.y + 6} size={20} fill={C.warn}>★</T>
      <T x={q.x} y={q.y - 14} size={11} fill={C.warn}>問題</T>
      {near.map((n, k) => (
        <motion.circle key={n.i} r={5} fill={C.warn} initial={{ cx: n.x, cy: n.y }} animate={{ cx: [n.x, n.x, 360], cy: [n.y, n.y, 26 + k * 22] }}
          transition={{ ...loop(running, 2.4, 0.4), times: [0, 0.35 + k * 0.05, 1] }} />
      ))}
      {near.map((n, k) => (
        <motion.rect key={`b${n.i}`} x={374} y={21 + k * 22} height={10} rx={5} fill={C.warn} fillOpacity={0.5} initial={{ width: 0 }} animate={{ width: [0, 0, 80 - k * 7] }}
          transition={{ ...loop(running, 2.4, 0.4), times: [0, 0.8, 1] }} />
      ))}
    </Stage>
  )
}
