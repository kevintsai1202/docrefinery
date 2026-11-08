import { FolderKanban } from 'lucide-react'
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select'
import { useCurrentProject } from '@/hooks/useCurrentProject'

/** 目前專案的下拉選單（放在需要專案的頁面頂端）；在專案工作區內由工作區標頭切換，不重複顯示。 */
export function ProjectSelect() {
  const { projects, project, setProject, inWorkspace } = useCurrentProject()
  if (inWorkspace) return null
  return (
    <Select value={project?.id ?? ''} onValueChange={setProject}>
      <SelectTrigger className="w-64" aria-label="專案">
        <FolderKanban className="size-4 text-muted-foreground" />
        <SelectValue placeholder="選擇專案" />
      </SelectTrigger>
      <SelectContent>
        {projects.map((p) => (
          <SelectItem key={p.id} value={p.id}>
            {p.name}
          </SelectItem>
        ))}
      </SelectContent>
    </Select>
  )
}
