import { motion, type Transition } from 'framer-motion'

/**
 * 處理過程的具象場景（SVG，viewBox 240×120，隨關卡寬度縮放）：把「資料被怎麼處理」畫成看得見的動作。
 * 每個場景在執行中循環播放，完成時播一次停在結果；顏色用 currentColor（外層設 text-primary）。
 */

/** 循環或播一次的轉場設定。 */
export function loop(running: boolean, duration: number, delay = 0): Transition {
  return running ? { duration, delay, repeat: Infinity, repeatDelay: 0.6, ease: 'easeInOut' } : { duration, delay, ease: 'easeOut' }
}

/** 場景外框。 */
export function Stage({ children, label }: { children: React.ReactNode; label: string }) {
  return (
    <svg viewBox="0 0 240 120" className="h-full max-h-64 w-full max-w-2xl text-primary" role="img" aria-label={label}>
      {children}
    </svg>
  )
}

/** 一頁文件的外框（含摺角）。 */
function Page({ x, y, w = 60, h = 80, opacity = 1 }: { x: number; y: number; w?: number; h?: number; opacity?: number }) {
  return (
    <g opacity={opacity}>
      <path d={`M${x} ${y} h${w - 10} l10 10 v${h - 10} h${-w} z`} fill="var(--card)" stroke="currentColor" strokeOpacity={0.5} />
      <path d={`M${x + w - 10} ${y} v10 h10`} fill="none" stroke="currentColor" strokeOpacity={0.5} />
    </g>
  )
}

/** 上傳：PDF 落進物件儲存，下方浮出雜湊值。 */
export function UploadScene({ running }: { running: boolean }) {
  return (
    <Stage label="上傳到物件儲存">
      <rect x={140} y={70} width={70} height={36} rx={6} fill="currentColor" fillOpacity={0.12} stroke="currentColor" strokeOpacity={0.5} />
      <text x={175} y={92} textAnchor="middle" fontSize={9} fill="currentColor">物件儲存</text>
      <motion.g initial={{ x: 0, y: 0, scale: 1 }} animate={{ x: [0, 110, 115], y: [0, 0, 40], scale: [1, 1, 0.35], opacity: [1, 1, 0] }} transition={loop(running, 1.8)}>
        <Page x={20} y={20} w={40} h={52} />
        <text x={40} y={52} textAnchor="middle" fontSize={9} fill="currentColor">PDF</text>
      </motion.g>
      <motion.text x={175} y={62} textAnchor="middle" fontSize={8} fill="currentColor" fontFamily="monospace" initial={{ opacity: 0 }} animate={{ opacity: [0, 0, 1] }} transition={loop(running, 1.8)}>
        sha256:9f3a…c1
      </motion.text>
    </Stage>
  )
}

/** 解析：掃描線由上往下，掃過的文字列、表格、圖片依序被框出。 */
export function ParseScene({ running }: { running: boolean }) {
  const blocks = [
    { y: 18, h: 6, w: 70, kind: '標題' },
    { y: 30, h: 4, w: 90, kind: '文字' },
    { y: 37, h: 4, w: 84, kind: '文字' },
    { y: 46, h: 28, w: 52, kind: '表格' },
    { y: 46, h: 28, w: 34, x: 66, kind: '圖片' },
    { y: 80, h: 4, w: 88, kind: '文字' },
  ]
  return (
    <Stage label="逐頁辨識版面">
      <Page x={6} y={8} w={104} h={100} />
      {blocks.map((b, i) => (
        <g key={i}>
          {b.kind === '表格' ? (
            <g opacity={0.5}>
              {[0, 1, 2, 3].map((r) => <line key={r} x1={12} x2={12 + b.w} y1={b.y + r * 9} y2={b.y + r * 9} stroke="currentColor" strokeWidth={0.6} />)}
              {[0, 1, 2].map((c) => <line key={c} x1={12 + c * 26} x2={12 + c * 26} y1={b.y} y2={b.y + 27} stroke="currentColor" strokeWidth={0.6} />)}
            </g>
          ) : b.kind === '圖片' ? (
            <path d={`M${b.x} ${b.y + b.h} l10 -14 l8 8 l6 -6 l10 12 z`} fill="currentColor" fillOpacity={0.25} />
          ) : (
            <rect x={12} y={b.y} width={b.w} height={b.h} rx={1} fill="currentColor" fillOpacity={0.25} />
          )}
          {/* 掃描線經過時框出並標上種類 */}
          <motion.rect
            x={(b.x ?? 12) - 2} y={b.y - 2} width={b.w + 4} height={b.h + 4} rx={2} fill="none" stroke="currentColor" strokeWidth={1.2}
            initial={{ opacity: 0 }} animate={{ opacity: [0, 0, 1, 1] }} transition={{ ...loop(running, 2.4), times: [0, (b.y - 8) / 100, (b.y + 4) / 100, 1] }}
          />
          {i !== 2 && <motion.text
            x={128} y={b.y + 5 + (b.kind === '圖片' ? 14 : 0)} fontSize={8} fill="currentColor"
            initial={{ opacity: 0, x: 10 }} animate={{ opacity: [0, 0, 1, 1], x: [10, 10, 0, 0] }} transition={{ ...loop(running, 2.4), times: [0, (b.y - 8) / 100, (b.y + 6) / 100, 1] }}
          >
            ← {b.kind}
          </motion.text>}
        </g>
      ))}
      <motion.rect x={4} width={108} height={3} fill="currentColor" fillOpacity={0.6} initial={{ y: 8 }} animate={{ y: [8, 106] }} transition={loop(running, 2.4)} />
    </Stage>
  )
}

/** 切塊與向量：整份文件裂成小塊、散開，每塊縮成一個點飛進右側向量空間。 */
export function ChunkScene({ running, chunks }: { running: boolean; chunks: number }) {
  const cols = 3
  const rows = 4
  const pieces = Array.from({ length: cols * rows }, (_, i) => ({ c: i % cols, r: Math.floor(i / cols), i }))
  return (
    <Stage label="切塊並轉成向量">
      {/* 向量空間：座標軸 */}
      <g opacity={0.35} stroke="currentColor">
        <line x1={160} y1={104} x2={232} y2={104} />
        <line x1={160} y1={104} x2={160} y2={24} />
        <line x1={160} y1={104} x2={196} y2={80} strokeDasharray="2 2" />
      </g>
      <text x={196} y={116} textAnchor="middle" fontSize={8} fill="currentColor">向量空間</text>
      {pieces.map(({ c, r, i }) => {
        const x0 = 14 + c * 20
        const y0 = 14 + r * 22
        // 散開的位置與最後落點（依序號偽隨機，固定不跳動）
        const sx = x0 + (c - 1) * 14
        const sy = y0 + (r - 1.5) * 8
        const tx = 168 + ((i * 37) % 60)
        const ty = 30 + ((i * 53) % 66)
        return (
          <motion.rect
            key={i}
            width={20} height={22} rx={0}
            fill="currentColor" fillOpacity={0.35} stroke="var(--card)" strokeWidth={1}
            initial={{ x: x0, y: y0, width: 20, height: 22, rx: 0 }}
            animate={{ x: [x0, x0, sx, sx, tx], y: [y0, y0, sy, sy, ty], width: [20, 20, 16, 16, 5], height: [22, 22, 18, 18, 5], rx: [0, 0, 2, 2, 2.5], fillOpacity: [0.35, 0.35, 0.5, 0.5, 0.9] }}
            transition={{ ...loop(running, 2.8, i * 0.04), times: [0, 0.2, 0.45, 0.55, 1] }}
          />
        )
      })}
      {/* 原文件外框：裂開後淡出 */}
      <motion.rect x={14} y={14} width={60} height={88} fill="none" stroke="currentColor" strokeWidth={1.5} animate={{ opacity: [1, 1, 0, 0, 0] }} transition={{ ...loop(running, 2.8), times: [0, 0.2, 0.45, 0.55, 1] }} />
      <text x={44} y={116} textAnchor="middle" fontSize={8} fill="currentColor">1 份文件 → {chunks || '…'} 塊</text>
    </Stage>
  )
}

/** 章節摘要：區塊疊成章節，長出摘要卡，最後打勾（檢驗忠於原文）。 */
export function DigestScene({ running }: { running: boolean }) {
  return (
    <Stage label="章節摘要並檢驗">
      {[0, 1, 2, 3].map((i) => (
        <motion.rect key={i} width={44} height={10} rx={2} fill="currentColor" fillOpacity={0.3}
          initial={{ x: 10 + (i % 2) * 30, y: 10 + i * 24 }}
          animate={{ x: [10 + (i % 2) * 30, 30, 30], y: [10 + i * 24, 40 + i * 6, 40 + i * 6] }}
          transition={{ ...loop(running, 2.6, i * 0.08), times: [0, 0.35, 1] }} />
      ))}
      <motion.path d="M84 60 H120" stroke="currentColor" strokeWidth={1.5} markerEnd="" initial={{ pathLength: 0 }} animate={{ pathLength: [0, 0, 1, 1] }} transition={{ ...loop(running, 2.6), times: [0, 0.35, 0.5, 1] }} />
      <motion.g initial={{ opacity: 0, scale: 0.6 }} animate={{ opacity: [0, 0, 1, 1], scale: [0.6, 0.6, 1, 1] }} transition={{ ...loop(running, 2.6), times: [0, 0.45, 0.6, 1] }} style={{ originX: '170px', originY: '60px' }}>
        <rect x={126} y={28} width={90} height={64} rx={6} fill="var(--card)" stroke="currentColor" />
        <text x={136} y={44} fontSize={9} fill="currentColor" fontWeight={600}>章節摘要</text>
        {[54, 62, 70].map((y, i) => <rect key={y} x={136} y={y} width={[66, 58, 44][i]} height={3} rx={1.5} fill="currentColor" fillOpacity={0.3} />)}
      </motion.g>
      <motion.g initial={{ opacity: 0, scale: 0 }} animate={{ opacity: [0, 0, 1, 1], scale: [0, 0, 1.2, 1] }} transition={{ ...loop(running, 2.6), times: [0, 0.75, 0.88, 1] }} style={{ originX: '210px', originY: '30px' }}>
        <circle cx={210} cy={30} r={10} fill="currentColor" />
        <path d="M205 30 l4 4 l7 -8" stroke="var(--card)" strokeWidth={2} fill="none" />
      </motion.g>
    </Stage>
  )
}

/** 議題歸類：區塊一塊塊飛進不同議題籃子。 */
export function ClassifyScene({ running }: { running: boolean }) {
  const bins = [{ x: 130, l: '議題 A' }, { x: 165, l: '議題 B' }, { x: 200, l: '議題 C' }]
  return (
    <Stage label="區塊歸到議題">
      {bins.map((b) => (
        <g key={b.x}>
          <path d={`M${b.x - 14} 74 l4 30 h20 l4 -30`} fill="currentColor" fillOpacity={0.1} stroke="currentColor" strokeOpacity={0.6} />
          <text x={b.x} y={116} textAnchor="middle" fontSize={8} fill="currentColor">{b.l}</text>
        </g>
      ))}
      {Array.from({ length: 9 }, (_, i) => {
        const bin = bins[(i * 2) % 3]
        const x0 = 12 + (i % 3) * 22
        const y0 = 16 + Math.floor(i / 3) * 22
        return (
          <motion.rect key={i} width={16} height={14} rx={2} fill="currentColor" fillOpacity={0.45}
            initial={{ x: x0, y: y0 }}
            animate={{ x: [x0, x0, bin.x - 8, bin.x - 8], y: [y0, y0, 50, 84 - (i % 3) * 5], opacity: [1, 1, 1, 0.9] }}
            transition={{ ...loop(running, 2.6), times: [0, i * 0.07, 0.5 + i * 0.04, 1] }} />
        )
      })}
    </Stage>
  )
}

/** 議題摘要：多張摘要卡合併成一份議題摘要。 */
export function SummaryScene({ running }: { running: boolean }) {
  return (
    <Stage label="彙整議題摘要">
      {[0, 1, 2].map((i) => (
        <motion.g key={i} initial={{ x: 0, y: 0 }} animate={{ x: [0, 0, 120 - i * 0, 120], y: [0, 0, 26 - i * 34 + 0, 26 - i * 34], opacity: [1, 1, 0, 0] }} transition={{ ...loop(running, 2.4, i * 0.1), times: [0, 0.2, 0.6, 1] }}>
          <rect x={14} y={8 + i * 36} width={60} height={28} rx={4} fill="var(--card)" stroke="currentColor" strokeOpacity={0.6} />
          <rect x={20} y={16 + i * 36} width={40} height={3} rx={1.5} fill="currentColor" fillOpacity={0.4} />
          <rect x={20} y={23 + i * 36} width={30} height={3} rx={1.5} fill="currentColor" fillOpacity={0.3} />
        </motion.g>
      ))}
      <motion.g initial={{ opacity: 0 }} animate={{ opacity: [0, 0, 1, 1] }} transition={{ ...loop(running, 2.4), times: [0, 0.5, 0.7, 1] }}>
        <rect x={130} y={22} width={96} height={76} rx={6} fill="var(--card)" stroke="currentColor" strokeWidth={1.5} />
        <text x={140} y={40} fontSize={9} fontWeight={600} fill="currentColor">議題摘要</text>
        {[50, 58, 66, 74, 82].map((y, i) => <rect key={y} x={140} y={y} width={[72, 66, 70, 52, 60][i]} height={3} rx={1.5} fill="currentColor" fillOpacity={0.3} />)}
      </motion.g>
    </Stage>
  )
}

/** 表格入庫：表格一列列被抽出、變成事實標籤，落進資料庫。 */
export function TableScene({ running, facts }: { running: boolean; facts: number }) {
  return (
    <Stage label="表格拆成事實入庫">
      {/* 表格 */}
      <rect x={10} y={14} width={84} height={14} fill="currentColor" fillOpacity={0.3} />
      <text x={14} y={24} fontSize={7} fill="currentColor">指標｜112年｜113年</text>
      {[0, 1, 2, 3].map((r) => (
        <motion.g key={r} initial={{ x: 0, y: 0 }} animate={{ x: [0, 0, 70, 120], y: [0, 0, 20 - r * 10, 64 - r * 18], scale: [1, 1, 0.7, 0.4], opacity: [1, 1, 1, 0] }} transition={{ ...loop(running, 2.6, r * 0.25), times: [0, 0.15, 0.6, 1] }}>
          <rect x={10} y={30 + r * 16} width={84} height={14} fill="var(--card)" stroke="currentColor" strokeOpacity={0.5} />
          <text x={14} y={40 + r * 16} fontSize={7} fill="currentColor">{['很滿意', '還算滿意', '不太滿意', '很不滿意'][r]}｜{[26, 48, 18, 8][r]}%｜{[29, 46, 17, 8][r]}%</text>
        </motion.g>
      ))}
      {/* 資料庫圓柱 */}
      <g transform="translate(170 54)">
        <path d="M-30 0 v40 a30 8 0 0 0 60 0 v-40" fill="currentColor" fillOpacity={0.12} stroke="currentColor" strokeOpacity={0.6} />
        <ellipse cx={0} cy={0} rx={30} ry={8} fill="currentColor" fillOpacity={0.25} stroke="currentColor" strokeOpacity={0.6} />
        <text x={0} y={28} textAnchor="middle" fontSize={8} fill="currentColor">table_fact</text>
        <motion.text x={0} y={42} textAnchor="middle" fontSize={8} fill="currentColor" fontFamily="monospace" initial={{ opacity: 0 }} animate={{ opacity: [0, 0, 1] }} transition={loop(running, 2.6, 0.8)}>
          {facts ? `${facts} 筆` : ''}
        </motion.text>
      </g>
    </Stage>
  )
}

/** 表格對齊：兩份文件的表格滑到同一個種類欄位、欄位對齊。 */
export function AlignScene({ running }: { running: boolean }) {
  return (
    <Stage label="跨文件表格對齊">
      <rect x={130} y={10} width={100} height={100} rx={6} fill="currentColor" fillOpacity={0.06} stroke="currentColor" strokeDasharray="3 3" strokeOpacity={0.6} />
      <text x={180} y={24} textAnchor="middle" fontSize={8} fill="currentColor">種類：工作滿意度</text>
      {[0, 1].map((i) => (
        <motion.g key={i} initial={{ x: 0, y: 0 }} animate={{ x: [0, 0, 128, 128], y: [0, 0, 22 - i * 22 + i * 30, 22 - i * 22 + i * 30] }} transition={{ ...loop(running, 2.4, i * 0.3), times: [0, 0.2, 0.7, 1] }}>
          <rect x={8} y={14 + i * 52} width={90} height={34} rx={3} fill="var(--card)" stroke="currentColor" strokeOpacity={0.6} />
          <text x={12} y={26 + i * 52} fontSize={7} fill="currentColor">{i === 0 ? '112 年報告・表 3-17' : '113 年報告・表 8'}</text>
          {[0, 1, 2].map((c) => <rect key={c} x={12 + c * 28} y={32 + i * 52} width={24} height={10} fill="currentColor" fillOpacity={0.25} />)}
        </motion.g>
      ))}
      {/* 對齊線 */}
      {[0, 1, 2].map((c) => (
        <motion.line key={c} x1={152 + c * 28} x2={152 + c * 28} y1={40} y2={104} stroke="currentColor" strokeDasharray="2 2" initial={{ opacity: 0 }} animate={{ opacity: [0, 0, 0.8, 0.8] }} transition={{ ...loop(running, 2.4), times: [0, 0.7, 0.85, 1] }} />
      ))}
    </Stage>
  )
}

/** 查詢檢索：問題落在向量點雲中，雷達圈擴散，最近的點亮起並被拉出排成命中清單。 */
export function VectorSearchScene({ running, hits }: { running: boolean; hits: number }) {
  const pts = Array.from({ length: 40 }, (_, i) => ({ x: 14 + ((i * 47) % 130), y: 12 + ((i * 29) % 96) }))
  const q = { x: 80, y: 60 }
  const near = [...pts].map((p, i) => ({ ...p, i, d: Math.hypot(p.x - q.x, p.y - q.y) })).sort((a, b) => a.d - b.d).slice(0, Math.min(6, hits || 6))
  const nearSet = new Set(near.map((n) => n.i))
  return (
    <Stage label="向量相似度檢索">
      {pts.map((p, i) => (
        <circle key={i} cx={p.x} cy={p.y} r={2.2} fill="currentColor" fillOpacity={nearSet.has(i) ? 0.2 : 0.3} />
      ))}
      <motion.circle cx={q.x} cy={q.y} fill="none" stroke="currentColor" strokeWidth={1} initial={{ r: 0, opacity: 0.8 }} animate={{ r: [0, 40], opacity: [0.8, 0] }} transition={loop(running, 1.6)} />
      <path d={`M${q.x} ${q.y - 6} l2 4 l4 0.5 l-3 3 l1 4.5 l-4 -2 l-4 2 l1 -4.5 l-3 -3 l4 -0.5 z`} fill="currentColor" />
      <text x={q.x} y={q.y - 10} textAnchor="middle" fontSize={7} fill="currentColor">問題</text>
      {near.map((n, k) => (
        <motion.circle key={n.i} r={3} fill="currentColor"
          initial={{ cx: n.x, cy: n.y }}
          animate={{ cx: [n.x, n.x, 196], cy: [n.y, n.y, 18 + k * 16], r: [3, 4, 3] }}
          transition={{ ...loop(running, 2.4, 0.4), times: [0, 0.35 + k * 0.05, 1] }} />
      ))}
      {near.map((n, k) => (
        <motion.rect key={`bar${n.i}`} x={204} y={15 + k * 16} height={6} rx={3} fill="currentColor" fillOpacity={0.4}
          initial={{ width: 0 }} animate={{ width: [0, 0, 30 - k * 3] }} transition={{ ...loop(running, 2.4, 0.4), times: [0, 0.8, 1] }} />
      ))}
    </Stage>
  )
}
