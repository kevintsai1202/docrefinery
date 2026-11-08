import { Construction } from 'lucide-react'
import { EmptyState } from '@/components/common/EmptyState'

/** 尚未改版的頁面：說明會在哪個階段完成，並提供舊版頁面的連結。 */
export function ComingSoon({ title, legacy }: { title: string; legacy?: string }) {
  return (
    <div className="mx-auto max-w-6xl space-y-6">
      <h1 className="text-2xl font-semibold tracking-tight">{title}</h1>
      <EmptyState icon={<Construction className="size-8" />} title="新版製作中">
        {legacy && (
          <a className="text-primary underline-offset-4 hover:underline" href={legacy}>
            先使用舊版頁面 →
          </a>
        )}
      </EmptyState>
    </div>
  )
}
