import { useEffect, useRef, useState } from 'react'

/** 串流狀態：connecting（連線中）、open（接收中）、done（後端送出 done 事件）、error（連線中斷，瀏覽器會自動重連）。 */
export type StreamStatus = 'idle' | 'connecting' | 'open' | 'done' | 'error'

/**
 * 訂閱後端的 SSE（Server-Sent Events）。
 * <p>
 * 後端送的是具名事件（例如時間軸是 `timeline`、查詢是 `run`），`EventSource.onmessage` 收不到具名事件，
 * 所以要逐一 `addEventListener`。收到 `done` 事件就關閉連線（不再自動重連）。
 *
 * @param url       串流網址；null 時不連線
 * @param eventName 要接收的資料事件名稱
 * @returns 最新一筆資料（JSON 解析後）與串流狀態
 */
export function useEventStream<T>(url: string | null, eventName: string): { data: T | null; status: StreamStatus } {
  const [data, setData] = useState<T | null>(null)
  const [status, setStatus] = useState<StreamStatus>('idle')
  /** 目前的連線（換網址或卸載時關閉）。 */
  const sourceRef = useRef<EventSource | null>(null)

  useEffect(() => {
    if (!url) {
      setStatus('idle')
      return
    }
    setData(null)
    setStatus('connecting')
    const es = new EventSource(url)
    sourceRef.current = es
    es.onopen = () => setStatus('open')
    es.addEventListener(eventName, (e) => {
      try {
        setData(JSON.parse((e as MessageEvent<string>).data) as T)
        setStatus('open')
      } catch {
        // 單筆格式錯誤不中斷串流
      }
    })
    es.addEventListener('done', () => {
      setStatus('done')
      es.close()
    })
    es.onerror = () => {
      // 已收到 done 而關閉的不算錯誤；其餘交給瀏覽器自動重連
      if (es.readyState !== EventSource.CLOSED) {
        setStatus('error')
      }
    }
    return () => {
      es.close()
      sourceRef.current = null
    }
  }, [url, eventName])

  return { data, status }
}
