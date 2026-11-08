/** 後端 API 的共用呼叫與型別（逐步補齊）。 */

/** API 錯誤：帶 HTTP 狀態碼。 */
export class ApiError extends Error {
  /** HTTP 狀態碼。 */
  readonly status: number

  constructor(status: number, message: string) {
    super(message)
    this.status = status
  }
}

/** GET JSON；非 2xx 丟 ApiError。 */
export async function getJson<T>(path: string): Promise<T> {
  const res = await fetch(path, { headers: { Accept: 'application/json' } })
  if (!res.ok) {
    throw new ApiError(res.status, `${path} 回應 HTTP ${res.status}`)
  }
  return (await res.json()) as T
}

/** 專案的議題。 */
export interface Topic {
  name: string
  description: string | null
  source: 'AI' | 'USER' | string
}

/** 專案。 */
export interface Project {
  id: string
  name: string
  domain: string | null
  createdAt: string
  topics: Topic[]
}
