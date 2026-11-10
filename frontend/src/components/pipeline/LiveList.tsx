import { AnimatePresence, motion } from 'framer-motion'
import type { ReactNode } from 'react'

/** 清單裡的一筆實際資料。id 要穩定：新資料進來時只有新的那幾筆做進場動畫。 */
export interface LiveItem {
  id: string
  title: string
  sub?: string
}

/**
 * 實際資料清單：列出這一關真的處理到的項目（章節標題、議題、表格名稱…），最新的在最上面。
 * 處理中每次更新，新項目從左邊（前一關的方向）滑進來、舊的往下讓位；總數比列出的多時說明只列最新幾筆。
 *
 * @param label 清單名稱（也是 aria-label），例如「最新切出的區塊」
 * @param items 要列出的項目（呼叫端已排好，最新在前）
 * @param total 這一關的總數；比 items 多時顯示「共 N 筆，列出最新 M 筆」
 * @param icon  每筆前面的小圖示
 */
export function LiveList({ label, items, total, icon }: { label: string; items: LiveItem[]; total?: number; icon?: ReactNode }) {
  if (items.length === 0) return null
  return (
    <div className="space-y-1">
      <p className="flex items-baseline justify-between gap-2 text-[11px] text-muted-foreground">
        <span className="font-medium text-foreground/80">{label}</span>
        {total != null && total > items.length && <span>共 {total.toLocaleString()} 筆，列出最新 {items.length} 筆</span>}
      </p>
      <ul className="space-y-1" aria-label={label}>
        <AnimatePresence initial>
          {items.map((it, i) => (
            <motion.li
              key={it.id}
              layout="position"
              initial={{ opacity: 0, x: -36 }}
              animate={{ opacity: 1, x: 0 }}
              exit={{ opacity: 0 }}
              transition={{ delay: Math.min(i, 8) * 0.07, type: 'spring', stiffness: 240, damping: 24 }}
              className="flex items-center gap-2 rounded-lg border bg-background/80 px-2 py-1 text-xs"
            >
              {icon && <span className="shrink-0 text-primary">{icon}</span>}
              <span className="min-w-0 flex-1 truncate font-medium" title={it.title}>{it.title}</span>
              {it.sub && <span className="max-w-[55%] shrink-0 truncate text-muted-foreground" title={it.sub}>{it.sub}</span>}
            </motion.li>
          ))}
        </AnimatePresence>
      </ul>
    </div>
  )
}
