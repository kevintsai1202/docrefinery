import { AnimatePresence, motion } from 'framer-motion'
import { ChevronRight } from 'lucide-react'
import { type ReactNode, useId, useState } from 'react'
import { cn } from '@/lib/utils'

/**
 * 可展開卡片：標題列顯示摘要（例如「切塊 42 塊」），點了以高度動畫展開內容；預設收合，避免畫面太亂。
 */
export function ExpandableCard({
  title,
  summary,
  icon,
  defaultOpen = false,
  children,
  className,
}: {
  title: ReactNode
  summary?: ReactNode
  icon?: ReactNode
  defaultOpen?: boolean
  children: ReactNode
  className?: string
}) {
  const [open, setOpen] = useState(defaultOpen)
  const id = useId()
  return (
    <section className={cn('rounded-xl border bg-card text-card-foreground shadow-xs', className)}>
      <button
        type="button"
        aria-expanded={open}
        aria-controls={id}
        onClick={() => setOpen((o) => !o)}
        className="flex w-full items-center gap-3 rounded-xl px-4 py-3 text-left outline-none hover:bg-muted/40 focus-visible:ring-2 focus-visible:ring-ring"
      >
        <motion.span animate={{ rotate: open ? 90 : 0 }} transition={{ duration: 0.15 }}>
          <ChevronRight className="size-4 text-muted-foreground" />
        </motion.span>
        {icon}
        <span className="font-medium">{title}</span>
        {summary && <span className="ml-auto text-sm text-muted-foreground">{summary}</span>}
      </button>
      <AnimatePresence initial={false}>
        {open && (
          <motion.div
            id={id}
            initial={{ height: 0, opacity: 0 }}
            animate={{ height: 'auto', opacity: 1 }}
            exit={{ height: 0, opacity: 0 }}
            transition={{ duration: 0.2, ease: 'easeOut' }}
            className="overflow-hidden"
          >
            <div className="border-t px-4 py-3">{children}</div>
          </motion.div>
        )}
      </AnimatePresence>
    </section>
  )
}
