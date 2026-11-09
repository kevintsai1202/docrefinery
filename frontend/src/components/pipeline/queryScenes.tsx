import { motion } from 'framer-motion'
import { C, Db, loop, Stage, T } from './scenes'

/**
 * 查詢各關的具象場景（檢索的向量點雲在 scenes.tsx）。由宣傳影片的場景移植，配色用主題變數（日間、夜間皆可）。
 * 內容用這筆查詢的實際資料：問題文字、類型、策略、文件名、表格事實與圖譜筆數、引用數。
 */

/** 理解問題：問題被拆成詞塊，飛到右邊排好，最後蓋上問題類型章。 */
export function AnalyzeScene({ running, question, type }: { running: boolean; question: string; type: string }) {
  // 依標點與常見虛詞切成詞塊（只取前 5 塊，示意用）
  const parts = question.split(/[，,、？?。與和的對有什麼跟]/).map((s) => s.trim()).filter((s) => s.length > 1).slice(0, 5)
  return (
    <Stage label="理解問題">
      <rect x={14} y={80} width={190} height={50} rx={25} fill={C.primary} />
      <T x={109} y={110} size={12} fill="var(--primary-foreground)">{question.length > 15 ? `${question.slice(0, 15)}…` : question}</T>
      {parts.map((p, i) => (
        <motion.g key={i} initial={{ x: 0, y: 0, opacity: 0 }} animate={{ x: [0, 0, 220], y: [0, 0, -68 + i * 30], opacity: [0, 1, 1] }}
          transition={{ ...loop(running, 2.4, i * 0.12), times: [0, 0.2, 1] }}>
          <rect x={30} y={93} width={Math.min(150, p.length * 13 + 16)} height={24} rx={12} fill={C.primary} fillOpacity={0.15} stroke={C.primary} strokeWidth={1} />
          <T x={38} y={110} size={12} anchor="start">{p.length > 10 ? `${p.slice(0, 10)}…` : p}</T>
        </motion.g>
      ))}
      <motion.g initial={{ opacity: 0, scale: 2 }} animate={{ opacity: [0, 0, 1], scale: [2, 2, 1] }} transition={{ ...loop(running, 2.4), times: [0, 0.75, 1] }} style={{ originX: '420px', originY: '196px' }}>
        <rect x={370} y={180} width={100} height={32} rx={6} fill="none" stroke={C.warn} strokeWidth={3} />
        <T x={420} y={202} size={15} fill={C.warn} weight={900}>{type}</T>
      </motion.g>
    </Stage>
  )
}

/** 選擇策略：問題節點分出三條檢索路線，選中的那條亮起並有光點流過。 */
export function StrategyScene({ running, strategy }: { running: boolean; strategy: string }) {
  const s = strategy.toLowerCase()
  const routes = [
    { l: '區塊', y: 50, on: !/section|full|document|digest|章節|全文/.test(s) },
    { l: '章節', y: 110, on: /section|章節/.test(s) },
    { l: '全文／摘要', y: 170, on: /full|document|digest|全文|摘要/.test(s) },
  ]
  return (
    <Stage label="選擇檢索策略">
      <circle cx={60} cy={110} r={24} fill={C.primary} fillOpacity={0.2} stroke={C.primary} strokeWidth={1.5} />
      <T x={60} y={115} size={13}>問題</T>
      {routes.map((r) => {
        const d = `M84 110 C 160 110, 180 ${r.y}, 280 ${r.y}`
        return (
          <g key={r.y}>
            <path d={d} fill="none" stroke={r.on ? C.accent : C.border} strokeWidth={r.on ? 4 : 2} />
            <T x={292} y={r.y + 5} size={15} fill={r.on ? C.accent : C.muted} anchor="start" weight={r.on ? 800 : 500}>{r.l}</T>
            {r.on && (
              <motion.circle r={6} fill={C.accent} style={{ offsetPath: `path("${d}")` }} animate={{ offsetDistance: ['0%', '100%'] }}
                transition={{ duration: 1.1, repeat: running ? Infinity : 2, ease: 'linear' }} />
            )}
          </g>
        )
      })}
      <T x={292} y={208} size={11} fill={C.muted} anchor="start">策略：{strategy}</T>
    </Stage>
  )
}

/** 擴展來源：命中的小區塊往上長成章節，再長成整份文件。 */
export function ExpandScene({ running, docs }: { running: boolean; docs: string[] }) {
  const list = (docs.length ? docs : ['文件']).slice(0, 3)
  const w = 420 / list.length
  return (
    <Stage label="向上擴展到章節與文件">
      {list.map((d, i) => {
        const x = 30 + i * w
        const t = { ...loop(running, 2.8, i * 0.2), times: [0, 0.15, 0.5, 1] }
        return (
          <g key={i}>
            <motion.rect x={x} rx={6} fill={C.primary} fillOpacity={0.15} stroke={C.primary} strokeWidth={1.8}
              initial={{ y: 160, width: 40, height: 26 }} animate={{ y: [160, 160, 100, 30], width: [40, 40, w * 0.6, w * 0.8], height: [26, 26, 86, 156] }} transition={t} />
            <motion.rect x={x + 6} width={28} height={12} rx={3} fill={C.warn} initial={{ y: 167 }} animate={{ y: [167, 167, 140, 112] }} transition={t} />
            <motion.g initial={{ opacity: 0 }} animate={{ opacity: [0, 0, 0, 1] }} transition={t}>
              <T x={x + w * 0.4} y={204} size={11} fill={C.muted}>{d.replace(/\.pdf$/i, '').slice(-14)}</T>
            </motion.g>
          </g>
        )
      })}
    </Stage>
  )
}

/** 關聯資料：左邊資料庫送出數值、右邊圖譜節點連線，匯進中間的回答素材；沒用到的一側變淡。 */
export function EnrichScene({ running, facts, graph }: { running: boolean; facts: boolean; graph: number }) {
  const nodes = [
    { x: 410, y: 34, l: '指標' }, { x: 456, y: 90, l: '年度' }, { x: 456, y: 150, l: '議題' }, { x: 410, y: 196, l: '文件' },
  ]
  return (
    <Stage label="補上表格數值與圖譜關聯">
      <rect x={180} y={84} width={120} height={56} rx={10} fill={C.card} stroke={C.fg} strokeWidth={1.8} />
      <T x={240} y={117} size={14} weight={800}>回答素材</T>
      <g opacity={facts ? 1 : 0.3}>
        <Db cx={70} cy={70} r={46} h={62} label={facts ? '表格事實' : '本題不查表格'} />
      </g>
      {facts && [0, 1, 2].map((i) => (
        <motion.text key={i} fontSize={12} fill={C.warn} fontFamily="monospace" fontWeight={700} initial={{ x: 90, y: 104, opacity: 0 }}
          animate={{ x: [90, 180], y: [104, 112], opacity: [0, 1, 0] }} transition={loop(running, 1.4, i * 0.4)}>
          數值
        </motion.text>
      ))}
      {nodes.map((n, i) => (
        <g key={i} opacity={graph ? 1 : 0.3}>
          <motion.path d={`M${n.x} ${n.y} L300 112`} stroke={C.ok} strokeWidth={1.5} strokeDasharray="4 3" fill="none" initial={{ pathLength: 0 }}
            animate={{ pathLength: [0, 1] }} transition={loop(running, 1.2, i * 0.2)} />
          <circle cx={n.x} cy={n.y} r={18} fill={C.card} stroke={C.ok} strokeWidth={1.5} />
          <T x={n.x} y={n.y + 4} size={11} fill={C.ok}>{n.l}</T>
        </g>
      ))}
      <T x={240} y={170} size={12} fill={C.muted}>{graph ? `圖譜 ${graph} 筆` : '圖譜'}</T>
    </Stage>
  )
}

/** 整理回答：四散的資料碎片匯聚成段落，引用編號浮現。 */
export function GenerateScene({ running, citations }: { running: boolean; citations: number }) {
  return (
    <Stage label="交給 AI 重組回答">
      {Array.from({ length: 10 }, (_, i) => (
        <motion.rect key={i} width={40} height={10} rx={5} fill={i % 2 ? C.accent : C.primary}
          initial={{ x: 20 + ((i * 97) % 420), y: 10 + ((i * 53) % 190), opacity: 0.9 }} animate={{ x: 200, y: 100, opacity: 0 }}
          transition={{ ...loop(running, 1.4, i * 0.05), ease: 'easeIn' }} />
      ))}
      <motion.g initial={{ opacity: 0 }} animate={{ opacity: [0, 0, 1] }} transition={{ ...loop(running, 2.6), times: [0, 0.5, 0.7] }}>
        <rect x={60} y={40} width={360} height={140} rx={14} fill={C.card} stroke={C.primary} strokeWidth={1.8} />
        {[0, 1, 2].map((k) => (
          <g key={k}>
            <rect x={80} y={66 + k * 34} width={[230, 200, 250][k]} height={8} rx={4} fill={C.muted} opacity={0.55} />
            <T x={[320, 290, 340][k] + 14} y={74 + k * 34} size={12} fill={C.primary} weight={800}>〔{k + 1}〕</T>
          </g>
        ))}
      </motion.g>
      <T x={240} y={208} size={12} fill={C.muted}>{citations ? `${citations} 處引用` : '標上出處'}</T>
    </Stage>
  )
}

/** 圖文報告：數字從資料庫落下，長條依序長出，排成一頁報告。 */
export function ReportScene({ running, ok }: { running: boolean; ok: boolean }) {
  const bars = [0.45, 0.7, 0.55, 0.9, 0.65]
  return (
    <Stage label="依數據重畫圖表、排成報告">
      <rect x={90} y={14} width={300} height={196} rx={12} fill={C.card} stroke={C.border} strokeWidth={1.5} />
      <rect x={110} y={30} width={160} height={12} rx={6} fill={C.fg} opacity={0.8} />
      {[0, 1, 2].map((k) => (
        <motion.g key={k} initial={{ opacity: 0 }} animate={{ opacity: [0, 1] }} transition={loop(running, 0.5, 0.2 + k * 0.15)}>
          <rect x={110 + k * 90} y={52} width={80} height={36} rx={6} fill={C.primary} fillOpacity={0.12} />
          <rect x={118 + k * 90} y={64} width={40} height={12} rx={4} fill={C.primary} />
        </motion.g>
      ))}
      {bars.map((h, i) => (
        <g key={i}>
          <motion.circle cx={130 + i * 52} r={4} fill={C.warn} initial={{ cy: 96, opacity: 1 }} animate={{ cy: [96, 190 - h * 80], opacity: [1, 0] }}
            transition={loop(running, 0.5, 0.6 + i * 0.15)} />
          <motion.rect x={116 + i * 52} width={28} rx={4} fill={C.primary} initial={{ y: 190, height: 0 }} animate={{ y: 190 - h * 80, height: h * 80 }}
            transition={{ ...loop(running, 0.6, 0.9 + i * 0.15), ease: 'backOut' }} />
        </g>
      ))}
      <T x={240} y={218} size={11} fill={C.muted}>{ok ? '圖表依數據重繪' : '純文字回答'}</T>
    </Stage>
  )
}
