/** 管理介面的 API 與型別：文件、處理時間軸、切塊、向量空間、設定。 */
import { ApiError, getJson, type Project, type Topic } from '@/lib/api'

/** 專案內的文件。 */
export interface DocumentRow {
  documentId: string
  projectId: string
  sourceName: string
  sizeBytes: number
  taskStatus: string
  pagesDone: number
  totalPages: number
  pageCount: number | null
  issueCount: number
  tableStatus: string | null
  alignStatus: string | null
  tableCount: number
  createdAt: string
}

/** 處理時間軸的一個階段。 */
export interface TimelineStage {
  stage: string
  label: string
  /** QUEUED／RUNNING／DONE／FAILED／SKIPPED…（後端正規化過的狀態） */
  status: string
  rawStatus: string
  counts: Record<string, unknown>
  startedAt: string | null
  error: string | null
}

/** 切塊。 */
export interface Chunk {
  id: string
  ordinal: number
  kind: string
  headingPath: string[]
  pageFrom: number
  pageTo: number
  blockIds: string[]
  content: string
}

/** 向量空間的點。 */
export interface VectorPoint {
  chunkId: string
  documentId: string
  sourceName: string
  kind: string
  pageFrom: number
  heading: string | null
  snippet: string
  x: number
  y: number
  z: number
}

/** 近鄰。 */
export interface Neighbor extends Omit<VectorPoint, 'x' | 'y' | 'z'> {
  similarity: number
}

/** 設定項。 */
export interface Setting {
  key: string
  group: string
  label: string
  description: string
  effect: string
  type: 'INT' | 'DOUBLE' | 'BOOLEAN' | 'ENUM' | 'JSON' | 'STRING_LIST' | 'URL' | 'DATA_SIZE' | 'DURATION' | string
  value: string
  defaultValue: string
  /** DEFAULT／GLOBAL／PROJECT：目前值來自哪一層 */
  source: string
  projectOverridable: boolean
  min: number | null
  max: number | null
  options: string[]
}

/** 唯讀資訊（金鑰遮罩、模型名稱等）。 */
export interface ReadOnlyItem {
  group: string
  label: string
  value: string
  note: string | null
}

export const documents = (projectId: string) =>
  getJson<DocumentRow[]>(`/api/v1/projects/${encodeURIComponent(projectId)}/documents`)

export const timeline = (documentId: string) =>
  getJson<TimelineStage[]>(`/api/v1/documents/${encodeURIComponent(documentId)}/timeline`)

/** 處理階段產出的一筆樣本（章節標題、議題、表格名稱…），給處理動畫列出實際資料。 */
export interface StageSample {
  title: string
  sub: string
}

/** 文件各處理階段最近產出的幾筆樣本（每階段最多 8 筆、最新在前），key 是階段代碼（index、digest、classify、summary、table、align）。 */
export const stageSamples = (documentId: string) =>
  getJson<Record<string, StageSample[]>>(`/api/v1/documents/${encodeURIComponent(documentId)}/samples`)

export const chunks = (documentId: string) => getJson<Chunk[]>(`/api/v1/documents/${encodeURIComponent(documentId)}/chunks`)

export const vectorSpace = (projectId: string) =>
  getJson<{ build: { built_at?: string; points?: number }; points: VectorPoint[] }>(
    `/api/v1/projects/${encodeURIComponent(projectId)}/vector-space`,
  )

export const neighbors = (projectId: string, chunkId: string, k = 8) =>
  getJson<Neighbor[]>(`/api/v1/projects/${encodeURIComponent(projectId)}/vector-space/neighbors?chunk=${encodeURIComponent(chunkId)}&k=${k}`)

export const settings = (projectId?: string | null) =>
  getJson<{ settings: Setting[]; readOnly: ReadOnlyItem[] }>(`/api/v1/settings${projectId ? `?projectId=${encodeURIComponent(projectId)}` : ''}`)

/** 送出請求；非 2xx 時讀出後端的錯誤說明丟 ApiError。 */
async function send(path: string, init: RequestInit): Promise<Response> {
  const res = await fetch(path, init)
  if (!res.ok) {
    let message = `HTTP ${res.status}`
    try {
      const body = (await res.json()) as { detail?: string; message?: string }
      message = body.detail ?? body.message ?? message
    } catch {
      // 不是 JSON
    }
    throw new ApiError(res.status, message)
  }
  return res
}

/** 修改設定（projectId 為 null＝全域）；回傳修改後的完整設定清單。 */
export async function saveSetting(key: string, value: string, projectId: string | null): Promise<Setting[]> {
  const res = await send(`/api/v1/settings/${encodeURIComponent(key)}`, {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ value, projectId, actor: 'web' }),
  })
  return (await res.json()) as Setting[]
}

/** 重設為上一層的值。 */
export async function resetSetting(key: string, projectId: string | null): Promise<Setting[]> {
  const q = new URLSearchParams({ actor: 'web' })
  if (projectId) q.set('projectId', projectId)
  const res = await send(`/api/v1/settings/${encodeURIComponent(key)}?${q}`, { method: 'DELETE' })
  return (await res.json()) as Setting[]
}

/** 上傳檔案；回傳文件 id 與是否重複。 */
export async function upload(projectId: string, file: File): Promise<{ documentId: string; duplicate: boolean }> {
  const form = new FormData()
  form.append('file', file)
  form.append('projectId', projectId)
  const res = await send('/api/v1/documents', { method: 'POST', body: form })
  return (await res.json()) as { documentId: string; duplicate: boolean }
}

/** 領域（建立專案時選擇）。 */
export interface Domain {
  id: string
  name: string
  description: string | null
  /** 領域預設議題（建立專案時帶入） */
  seedTopics?: { name: string; description: string | null }[]
  /** 內建（profiles/*.yaml，唯讀）或設定頁新增的自訂領域 */
  builtin?: boolean
  /** 自訂領域：表格種類範本沿用的內建領域 */
  baseDomain?: string | null
}

export const domains = () => getJson<Domain[]>('/api/v1/domains')

/** 設定頁新增／修改領域的內容。baseDomain：表格種類範本沿用的內建領域。 */
export interface DomainInput {
  name: string
  description: string | null
  seedTopics: { name: string; description: string | null }[]
  baseDomain: string | null
}

/** 新增自訂領域（代號由後端產生）。 */
export async function createDomain(input: DomainInput): Promise<Domain> {
  const res = await send('/api/v1/domains', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(input) })
  return (await res.json()) as Domain
}

/** 修改自訂領域（內建領域後端會拒絕）。 */
export async function updateDomain(id: string, input: DomainInput): Promise<Domain> {
  const res = await send(`/api/v1/domains/${encodeURIComponent(id)}`, { method: 'PUT', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(input) })
  return (await res.json()) as Domain
}

/** 刪除自訂領域（有專案在用時後端回 409）。 */
export async function deleteDomain(id: string): Promise<void> {
  await send(`/api/v1/domains/${encodeURIComponent(id)}`, { method: 'DELETE' })
}

/** 建立專案；回傳新專案。 */
export async function createProject(name: string, domain: string | null): Promise<{ id: string }> {
  const res = await send('/api/v1/projects', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ name, domain }),
  })
  return (await res.json()) as { id: string }
}

/** 取代專案的議題（議題內容有變時後端會重新歸類）；回傳更新後的專案。 */
export async function saveTopics(projectId: string, topics: Topic[]): Promise<Project> {
  const res = await send(`/api/v1/projects/${encodeURIComponent(projectId)}/topics`, {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(topics.map((t) => ({ name: t.name, description: t.description, source: t.source }))),
  })
  return (await res.json()) as Project
}

/** 依領域與已上傳文件請 AI 建議議題（不存檔；沒有 LLM 金鑰時 503）。 */
export async function suggestTopics(projectId: string): Promise<Topic[]> {
  const res = await send(`/api/v1/projects/${encodeURIComponent(projectId)}/topic-suggestions`, { method: 'POST' })
  const body = (await res.json()) as { topics: { name: string; description: string | null }[] }
  return body.topics.map((t) => ({ ...t, source: 'AI' }))
}

/** 文件的表格（清單）。 */
export interface DocTable {
  id: string
  pageNo: number
  blockId: string | null
  title: string | null
  unit: string | null
  factCount: number
}

export const docTables = (documentId: string) =>
  getJson<{ tables: DocTable[] }>(`/api/v1/documents/${encodeURIComponent(documentId)}/tables`).then((r) => r.tables ?? [])

/** 表格的原始二維格子（解析出的儲存格，跨列跨欄已展開）。 */
export interface RawTable {
  caption: string | null
  numRows: number
  numCols: number
  grid: string[][]
}

export const tableGrid = (tableId: string) =>
  getJson<{ rawTable: RawTable | null }>(`/api/v1/tables/${encodeURIComponent(tableId)}`).then((r) => r.rawTable)
