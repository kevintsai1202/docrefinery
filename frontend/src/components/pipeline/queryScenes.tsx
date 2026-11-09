import { motion } from 'framer-motion'
import { loop, Stage } from './scenes'

/**
 * 查詢前段四關的具象場景（理解、策略、擴展、關聯）；檢索、整理、報告的場景在 scenes.tsx 與 QueryFlow。
 * 都用這筆查詢的實際資料（問題文字、類型、策略、文件名、圖譜筆數）。
 */

/** 理解問題：問題被拆成詞塊，飛到右邊排好，最後蓋上問題類型章。 */
export function AnalyzeScene({ running, question, type }: { running: boolean; question: string; type: string }) {
  // 依標點與常見虛詞切成詞塊（只取前 6 塊，示意用）
  const parts = question
    .split(/[，,、？?。與和的對有什麼]/)
    .map((s) => s.trim())
    .filter((s) => s.length > 1)
    .slice(0, 6)
  return (
    <Stage label="理解問題">
      <rect x={6} y={44} width={100} height={32} rx={6} fill="var(--card)" stroke="currentColor" strokeOpacity={0.5} />
      <text x={56} y={64} textAnchor="middle" fontSize={8} fill="currentColor">
        {question.slice(0, 13)}…
      </text>
      {parts.map((p, i) => (
        <motion.g
          key={i}
          initial={{ x: 0, y: 0, opacity: 0 }}
          animate={{ x: [0, 0, 120], y: [0, 0, -38 + i * 14], opacity: [0, 1, 1] }}
          transition={{ ...loop(running, 2.4, i * 0.12), times: [0, 0.2, 1] }}
        >
          <rect x={30} y={54} width={Math.min(70, p.length * 8 + 8)} height={12} rx={6} fill="currentColor" fillOpacity={0.2} />
          <text x={34} y={63} fontSize={7.5} fill="currentColor">
            {p.slice(0, 8)}
          </text>
        </motion.g>
      ))}
      <motion.g
        initial={{ opacity: 0, scale: 2 }}
        animate={{ opacity: [0, 0, 1], scale: [2, 2, 1] }}
        transition={{ ...loop(running, 2.4), times: [0, 0.75, 1] }}
        style={{ originX: '205px', originY: '104px' }}
      >
        <rect x={176} y={96} width={58} height={16} rx={4} fill="currentColor" />
        <text x={205} y={107} textAnchor="middle" fontSize={8} fill="var(--card)" fontWeight={600}>
          {type}
        </text>
      </motion.g>
    </Stage>
  )
}

/** 選擇策略：問題節點分出三條檢索路線，選中的那條亮起並有光點流動。 */
export function StrategyScene({ running, strategy }: { running: boolean; strategy: string }) {
  const s = strategy.toLowerCase()
  const routes = [
    { l: '區塊（精準查數字）', y: 24, on: !/section|full|document|digest/.test(s) },
    { l: '章節（看前後文）', y: 60, on: /section/.test(s) },
    { l: '全文／摘要（綜覽）', y: 96, on: /full|document|digest/.test(s) },
  ]
  return (
    <Stage label="選擇檢索策略">
      <circle cx={30} cy={60} r={13} fill="currentColor" fillOpacity={0.2} stroke="currentColor" />
      <text x={30} y={63} textAnchor="middle" fontSize={8} fill="currentColor">
        問題
      </text>
      {routes.map((r) => {
        const d = `M43 60 C 80 60, 90 ${r.y}, 130 ${r.y}`
        return (
          <g key={r.y}>
            <path d={d} fill="none" stroke="currentColor" strokeOpacity={r.on ? 1 : 0.2} strokeWidth={r.on ? 2 : 1} />
            <text x={136} y={r.y + 3} fontSize={8} fill="currentColor" fillOpacity={r.on ? 1 : 0.4} fontWeight={r.on ? 600 : 400}>
              {r.l}
            </text>
            {r.on && (
              <motion.circle
                r={3.5}
                fill="currentColor"
                style={{ offsetPath: `path("${d}")` }}
                animate={{ offsetDistance: ['0%', '100%'] }}
                transition={{ duration: 1, repeat: running ? Infinity : 2, ease: 'linear' }}
              />
            )}
          </g>
        )
      })}
      <text x={136} y={116} fontSize={7} fill="currentColor" fillOpacity={0.6}>
        策略：{strategy}
      </text>
    </Stage>
  )
}

/** 擴展來源：命中的小區塊往上長成章節，再長成整份文件（向上擴展，補足前後文）。 */
export function ExpandScene({ running, docs }: { running: boolean; docs: string[] }) {
  const list = (docs.length ? docs : ['文件']).slice(0, 3)
  return (
    <Stage label="向上擴展到章節與文件">
      {list.map((d, i) => {
        const x = 16 + i * 76
        const t = { ...loop(running, 2.6, i * 0.2), times: [0, 0.15, 0.5, 1] }
        return (
          <g key={i}>
            {/* 同一個框由區塊大小 → 章節 → 文件 */}
            <motion.rect
              x={x}
              rx={3}
              fill="currentColor"
              fillOpacity={0.15}
              stroke="currentColor"
              initial={{ y: 92, width: 18, height: 12 }}
              animate={{ y: [92, 92, 58, 22], width: [18, 18, 44, 64], height: [12, 12, 46, 82] }}
              transition={t}
            />
            {/* 原本命中的區塊（實心）留在框內 */}
            <motion.rect x={x + 3} width={12} height={6} rx={1} fill="currentColor" initial={{ y: 95 }} animate={{ y: [95, 95, 80, 64] }} transition={t} />
            <motion.text
              x={x + 32}
              y={16}
              textAnchor="middle"
              fontSize={7}
              fill="currentColor"
              initial={{ opacity: 0 }}
              animate={{ opacity: [0, 0, 0, 1] }}
              transition={t}
            >
              {d.replace(/\.pdf$/, '').slice(-14)}
            </motion.text>
          </g>
        )
      })}
      <text x={232} y={116} textAnchor="end" fontSize={7} fill="currentColor" fillOpacity={0.6}>
        區塊 → 章節 → 文件
      </text>
    </Stage>
  )
}

/** 關聯資料：左邊資料庫送出數值、右邊圖譜節點連線，兩者匯進中間的回答素材；沒用到的一側變淡。 */
export function EnrichScene({ running, facts, graph }: { running: boolean; facts: boolean; graph: number }) {
  const nodes = [
    { x: 196, y: 24, l: '指標' },
    { x: 226, y: 52, l: '年度' },
    { x: 200, y: 96, l: '文件' },
    { x: 228, y: 86, l: '議題' },
  ]
  return (
    <Stage label="補上表格數值與圖譜關聯">
      <rect x={90} y={44} width={60} height={32} rx={6} fill="var(--card)" stroke="currentColor" strokeWidth={1.5} />
      <text x={120} y={63} textAnchor="middle" fontSize={8} fill="currentColor">
        回答素材
      </text>
      <g transform="translate(36 40)" opacity={facts ? 1 : 0.3}>
        <path d="M-22 0 v34 a22 6 0 0 0 44 0 v-34" fill="currentColor" fillOpacity={0.12} stroke="currentColor" />
        <ellipse rx={22} ry={6} fill="currentColor" fillOpacity={0.25} stroke="currentColor" />
        <text y={52} textAnchor="middle" fontSize={7} fill="currentColor">
          {facts ? '表格事實' : '本題不查表格'}
        </text>
      </g>
      {facts &&
        [0, 1, 2].map((i) => (
          <motion.text
            key={i}
            fontSize={7}
            fill="currentColor"
            fontFamily="monospace"
            initial={{ x: 40, y: 56, opacity: 0 }}
            animate={{ x: [40, 96], y: [56, 60], opacity: [0, 1, 0] }}
            transition={loop(running, 1.4, i * 0.4)}
          >
            123.4
          </motion.text>
        ))}
      {nodes.map((n, i) => (
        <g key={i} opacity={graph ? 1 : 0.3}>
          <motion.path
            d={`M${n.x} ${n.y} L150 60`}
            stroke="currentColor"
            strokeDasharray="3 2"
            fill="none"
            initial={{ pathLength: 0 }}
            animate={{ pathLength: [0, 1] }}
            transition={loop(running, 1.2, i * 0.2)}
          />
          <circle cx={n.x} cy={n.y} r={9} fill="var(--card)" stroke="currentColor" />
          <text x={n.x} y={n.y + 3} textAnchor="middle" fontSize={6} fill="currentColor">
            {n.l}
          </text>
        </g>
      ))}
      <text x={212} y={116} textAnchor="middle" fontSize={7} fill="currentColor">
        {graph ? `圖譜 ${graph} 筆` : '圖譜'}
      </text>
    </Stage>
  )
}
