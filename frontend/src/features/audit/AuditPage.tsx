import { Skeleton } from '@/components/ui/skeleton'
import { useCurrentProject } from '@/hooks/useCurrentProject'
import { AuditPanel } from './AuditPanel'

/** 稽核分頁：目前專案的表內加總一致性與跨表差異。 */
export function AuditPage() {
  const { project } = useCurrentProject()
  if (!project) return <Skeleton className="mx-auto h-96 max-w-7xl rounded-2xl" />
  return (
    <div className="mx-auto max-w-7xl">
      <AuditPanel key={project.id} projectId={project.id} />
    </div>
  )
}
