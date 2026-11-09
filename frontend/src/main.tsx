import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { BrowserRouter } from 'react-router'
import App from '@/App'
import { TooltipProvider } from '@/components/ui/tooltip'
import '@/index.css'

/** 資料查詢的共用快取：視窗回到前景不自動重抓（即時資料走 SSE）。 */
const queryClient = new QueryClient({
  defaultOptions: { queries: { refetchOnWindowFocus: false, retry: 1 } },
})

/**
 * 部署後舊分頁的白畫面：舊版 index 要延後載入的頁面（設定、查詢…）時，舊檔名已被新版取代而 404，
 * React.lazy 失敗就整頁空白。Vite 在動態載入失敗時發出 vite:preloadError，這裡改成自動重新整理拿新版。
 * 10 秒內只重整一次，避免檔案真的不存在時無限重整。
 */
window.addEventListener('vite:preloadError', (e) => {
  const KEY = 'docrefinery-chunk-reload'
  const last = Number(sessionStorage.getItem(KEY) ?? 0)
  if (Date.now() - last < 10_000) return
  sessionStorage.setItem(KEY, String(Date.now()))
  e.preventDefault()
  window.location.reload()
})

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <QueryClientProvider client={queryClient}>
      <TooltipProvider>
        <BrowserRouter basename="/app">
          <App />
        </BrowserRouter>
      </TooltipProvider>
    </QueryClientProvider>
  </StrictMode>,
)
