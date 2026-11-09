import { createContext } from 'react'
import type { Source } from '@/lib/query'

/** 報告元件需要的外部資料：送進回答的來源（引用編號 → 文件、頁碼、區塊），點引用時開側邊明細。 */
export interface ReportEnv {
  sources: Source[]
  onOpen: (n: number) => void
}

/** 報告元件共用的來源資料（registry 與新元件共用，獨立成檔避免互相引用）。 */
export const ReportContext = createContext<ReportEnv>({ sources: [], onOpen: () => {} })
