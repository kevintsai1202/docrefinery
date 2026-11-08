import type { ReactNode } from 'react'
import { cn } from '@/lib/utils'

/** 數值徽章：圖示＋數字＋說明，例如「📄 12 頁」。tone 決定顏色（warn 用於待審、錯誤數）。 */
export function StatBadge({
  icon,
  value,
  label,
  tone = 'default',
}: {
  icon?: ReactNode
  value: ReactNode
  label: string
  tone?: 'default' | 'primary' | 'warn' | 'danger'
}) {
  return (
    <span
      className={cn(
        'inline-flex items-center gap-1.5 rounded-full border px-2.5 py-1 text-xs',
        tone === 'default' && 'bg-muted/50 text-foreground',
        tone === 'primary' && 'border-primary/30 bg-primary/10 text-primary',
        tone === 'warn' && 'border-amber-500/30 bg-amber-500/10 text-amber-700 dark:text-amber-400',
        tone === 'danger' && 'border-destructive/30 bg-destructive/10 text-destructive',
      )}
    >
      {icon}
      <span className="font-semibold tabular-nums">{value}</span>
      <span className="text-muted-foreground">{label}</span>
    </span>
  )
}
