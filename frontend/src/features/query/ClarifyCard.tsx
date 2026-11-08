import { motion } from 'framer-motion'
import { Check, HelpCircle, Send } from 'lucide-react'
import { useState } from 'react'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import type { Clarification } from '@/lib/query'
import { cn } from '@/lib/utils'

/**
 * 反問：選項以卡片呈現，點一下即選取；只有「其他」才需要打字。選好按「繼續查詢」把回答帶回後端。
 */
export function ClarifyCard({
  clarification,
  busy,
  onAnswer,
}: {
  clarification: Clarification
  busy?: boolean
  onAnswer: (value: string) => void
}) {
  const [picked, setPicked] = useState<string | null>(null)
  const [other, setOther] = useState('')
  const OTHER = '__other__'
  const value = picked === OTHER ? other.trim() : picked

  return (
    <motion.section
      initial={{ opacity: 0, y: 12, scale: 0.98 }}
      animate={{ opacity: 1, y: 0, scale: 1 }}
      transition={{ type: 'spring', stiffness: 220, damping: 22 }}
      className="rounded-2xl border border-primary/30 bg-gradient-to-br from-primary/10 via-card to-card p-5 shadow-sm"
      aria-label="需要補充條件"
    >
      <div className="mb-4 flex items-center gap-2">
        <span className="flex size-8 items-center justify-center rounded-full bg-primary/15 text-primary">
          <HelpCircle className="size-4" />
        </span>
        <h2 className="font-medium">{clarification.question}</h2>
      </div>
      <div className="grid gap-2 sm:grid-cols-2 lg:grid-cols-3" role="radiogroup">
        {clarification.options.map((o, i) => (
          <motion.button
            key={o}
            type="button"
            role="radio"
            aria-checked={picked === o}
            initial={{ opacity: 0, y: 6 }}
            animate={{ opacity: 1, y: 0 }}
            transition={{ delay: i * 0.04 }}
            onClick={() => setPicked(o)}
            onDoubleClick={() => onAnswer(o)}
            className={cn(
              'flex items-center justify-between gap-2 rounded-xl border bg-background px-4 py-3 text-left text-sm transition-all hover:border-primary/50 hover:shadow-sm',
              picked === o && 'border-primary bg-primary/5 ring-2 ring-primary/30',
            )}
          >
            <span>{o}</span>
            {picked === o && <Check className="size-4 text-primary" />}
          </motion.button>
        ))}
        {clarification.allowOther && (
          <button
            type="button"
            role="radio"
            aria-checked={picked === OTHER}
            onClick={() => setPicked(OTHER)}
            className={cn(
              'rounded-xl border border-dashed bg-background px-4 py-3 text-left text-sm text-muted-foreground hover:border-primary/50',
              picked === OTHER && 'border-primary text-foreground ring-2 ring-primary/30',
            )}
          >
            {picked === OTHER ? (
              <Input
                autoFocus
                value={other}
                onChange={(e) => setOther(e.target.value)}
                onKeyDown={(e) => e.key === 'Enter' && other.trim() && onAnswer(other.trim())}
                placeholder="自行輸入…"
                className="h-7"
                onClick={(e) => e.stopPropagation()}
              />
            ) : (
              '其他…'
            )}
          </button>
        )}
      </div>
      <div className="mt-4 flex justify-end">
        <Button disabled={!value || busy} onClick={() => value && onAnswer(value)}>
          <Send className="size-4" />
          繼續查詢
        </Button>
      </div>
    </motion.section>
  )
}
