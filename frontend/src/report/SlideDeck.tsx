import type { Spec } from '@json-render/core'
import { AnimatePresence, motion, type Variants } from 'framer-motion'
import { ChevronLeft, ChevronRight, Maximize, Printer, X } from 'lucide-react'
import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import { Button } from '@/components/ui/button'
import { Cited } from '@/features/query/Cited'
import type { ReportEnv } from './reportContext'
import { ReportView } from './ReportView'
import { pageAt, type SlidePage, toSlides, type Transition } from './slides'

/** 換頁效果（方向 dir：1 往後、-1 往前）。 */
const VARIANTS: Record<Transition, Variants> = {
  fade: { enter: { opacity: 0 }, center: { opacity: 1 }, exit: { opacity: 0 } },
  slide: {
    enter: (dir: number) => ({ x: dir * 80, opacity: 0 }),
    center: { x: 0, opacity: 1 },
    exit: (dir: number) => ({ x: dir * -80, opacity: 0 }),
  },
  zoom: { enter: { scale: 0.92, opacity: 0 }, center: { scale: 1, opacity: 1 }, exit: { scale: 1.04, opacity: 0 } },
}

/** 一頁的內容：標題頁自己畫；內容頁是頁標題＋同一套 json-render 元件（mode 讓 Section／Slide 不畫卡片）。 */
function PageBody({ page, step, env }: { page: SlidePage; step: number; env: ReportEnv }) {
  if (page.kind === 'title') {
    return (
      <div className="flex h-full flex-col items-start justify-center gap-6">
        <span className="h-1.5 w-16 rounded-full bg-primary" />
        <h1 className="text-4xl font-semibold tracking-tight md:text-5xl">{page.title}</h1>
        {page.summary && (
          <p className="max-w-3xl text-lg leading-relaxed text-muted-foreground">
            <Cited text={page.summary} sources={env.sources} onOpen={env.onOpen} />
          </p>
        )}
      </div>
    )
  }
  const spec = pageAt(page, step)
  return (
    <div className="space-y-6">
      {page.title && (
        <h2 className="flex items-center gap-3 text-2xl font-semibold tracking-tight md:text-3xl">
          <span className="h-7 w-1.5 rounded-full bg-primary" />
          {page.title}
        </h2>
      )}
      {spec && <ReportView spec={spec as Spec} env={env} fallback={null} />}
    </div>
  )
}

/** 輸入框裡按鍵不當翻頁。 */
const typing = (t: EventTarget | null) => t instanceof HTMLElement && (t.isContentEditable || ['INPUT', 'TEXTAREA', 'SELECT'].includes(t.tagName))

/**
 * 投影片與沉浸式長頁（同一份報告 JSON，切頁規則見 slides.ts）。蓋在整個畫面上（portal 到 body）。
 * 投影片：←／→／空白鍵／PageUp／PageDown 翻頁（頁內元素逐一出現），Home／End 首末頁，F 全螢幕，P 列印（每頁一張），Esc 關閉。
 * 長頁：每頁佔一屏，捲到時淡入。
 */
export function SlideDeck({ spec, env, mode, onClose }: { spec: Spec; env: ReportEnv; mode: 'slides' | 'immersive'; onClose: () => void }) {
  const pages = useMemo(() => toSlides(spec), [spec])
  /** 目前頁、頁內第幾步、翻頁方向 */
  const [pos, setPos] = useState({ idx: 0, step: 1, dir: 1 })
  const [printing, setPrinting] = useState(false)
  const box = useRef<HTMLDivElement>(null)
  const deckEnv = useMemo<ReportEnv>(() => ({ ...env, mode }), [env, mode])
  const page = pages[pos.idx]

  const next = useCallback(() => setPos((p) => {
    if (p.step < pages[p.idx].steps) return { ...p, step: p.step + 1, dir: 1 }
    return p.idx < pages.length - 1 ? { idx: p.idx + 1, step: 1, dir: 1 } : p
  }), [pages])
  const prev = useCallback(() => setPos((p) => {
    if (p.step > 1) return { ...p, step: p.step - 1, dir: -1 }
    return p.idx > 0 ? { idx: p.idx - 1, step: pages[p.idx - 1].steps, dir: -1 } : p
  }), [pages])
  const go = useCallback((idx: number) => setPos((p) => ({ idx, step: idx >= p.idx ? 1 : pages[idx].steps, dir: idx >= p.idx ? 1 : -1 })), [pages])
  const fullscreen = useCallback(() => {
    if (document.fullscreenElement) void document.exitFullscreen()
    else void box.current?.requestFullscreen?.()
  }, [])

  // 列印：只印投影片（body 加 class，CSS 隱藏 #root），每頁一張
  useEffect(() => {
    if (!printing) return
    document.body.classList.add('deck-printing')
    const done = () => setPrinting(false)
    window.addEventListener('afterprint', done)
    const t = setTimeout(() => window.print(), 600) // 等圖表畫好
    return () => {
      clearTimeout(t)
      window.removeEventListener('afterprint', done)
      document.body.classList.remove('deck-printing')
    }
  }, [printing])

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (typing(e.target) || e.ctrlKey || e.metaKey || e.altKey) return
      const k = e.key
      if (k === 'Escape') {
        if (!document.fullscreenElement) onClose()
        return
      }
      if (mode !== 'slides') return
      if (['ArrowRight', 'PageDown', ' ', 'Enter'].includes(k)) next()
      else if (['ArrowLeft', 'PageUp', 'Backspace'].includes(k)) prev()
      else if (k === 'Home') go(0)
      else if (k === 'End') go(pages.length - 1)
      else if (k === 'f' || k === 'F') fullscreen()
      else if (k === 'p' || k === 'P') setPrinting(true)
      else return
      e.preventDefault()
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [mode, next, prev, go, fullscreen, onClose, pages.length])

  if (!page) return null
  const label = mode === 'slides' ? '投影片' : '沉浸式長頁'

  return createPortal(
    <div ref={box} role="dialog" aria-modal="true" aria-label={label} className="deck fixed inset-0 z-50 flex flex-col bg-background text-foreground">
      <header className="flex items-center gap-2 border-b px-4 py-2 print:hidden">
        <p className="min-w-0 flex-1 truncate text-sm text-muted-foreground">{pages[0].title}</p>
        {mode === 'slides' && (
          <>
            <span className="text-sm tabular-nums text-muted-foreground" aria-label="頁碼">{pos.idx + 1} / {pages.length}</span>
            <Button variant="ghost" size="icon" aria-label="上一頁" onClick={prev} disabled={pos.idx === 0 && pos.step === 1}><ChevronLeft /></Button>
            <Button variant="ghost" size="icon" aria-label="下一頁" onClick={next} disabled={pos.idx === pages.length - 1 && pos.step >= page.steps}><ChevronRight /></Button>
            <Button variant="ghost" size="icon" aria-label="全螢幕" title="全螢幕（F）" onClick={fullscreen}><Maximize /></Button>
            <Button variant="ghost" size="icon" aria-label="列印" title="列印成 PDF（P）" onClick={() => setPrinting(true)}><Printer /></Button>
          </>
        )}
        <Button variant="ghost" size="icon" aria-label="關閉" title="關閉（Esc）" onClick={onClose}><X /></Button>
      </header>

      {printing ? (
        // 列印版：全部頁面展開、每頁一張
        <div className="flex-1 overflow-auto print:overflow-visible">
          {pages.map((p) => (
            <section key={p.key} className="deck-print-page mx-auto aspect-video w-full max-w-6xl overflow-hidden p-12">
              <PageBody page={p} step={p.steps} env={deckEnv} />
            </section>
          ))}
        </div>
      ) : mode === 'slides' ? (
        <>
          <main className="relative flex min-h-0 flex-1 items-center justify-center overflow-hidden p-4 md:p-8" onClick={(e) => e.target === e.currentTarget && next()}>
            <AnimatePresence mode="wait" custom={pos.dir} initial={false}>
              <motion.section
                key={page.key}
                custom={pos.dir}
                variants={VARIANTS[page.transition]}
                initial="enter"
                animate="center"
                exit="exit"
                transition={{ duration: 0.35, ease: 'easeOut' }}
                aria-label={`第 ${pos.idx + 1} 頁`}
                className="h-full max-h-full w-full max-w-6xl overflow-y-auto rounded-2xl border bg-card p-8 shadow-sm md:aspect-video md:h-auto md:p-12"
              >
                <PageBody page={page} step={pos.step} env={deckEnv} />
              </motion.section>
            </AnimatePresence>
          </main>
          {/* 進度條＋頁點（可點） */}
          <footer className="flex items-center gap-1.5 px-4 pb-3">
            {pages.map((p, i) => (
              <button
                key={p.key}
                type="button"
                aria-label={`跳到第 ${i + 1} 頁`}
                onClick={() => go(i)}
                className={`h-1.5 flex-1 rounded-full transition-colors ${i <= pos.idx ? 'bg-primary' : 'bg-muted'}`}
              />
            ))}
          </footer>
        </>
      ) : (
        // 沉浸式長頁：每頁一屏、捲動吸附、捲到時淡入
        <main className="flex-1 snap-y snap-mandatory overflow-y-auto">
          {pages.map((p, i) => (
            <section key={p.key} aria-label={`第 ${i + 1} 頁`} className="flex min-h-full snap-start items-center justify-center px-4 py-16 md:px-10">
              <motion.div
                initial={{ opacity: 0, y: 40 }}
                whileInView={{ opacity: 1, y: 0 }}
                viewport={{ once: true, amount: 0.25 }}
                transition={{ duration: 0.6, ease: 'easeOut' }}
                className="w-full max-w-5xl"
              >
                <PageBody page={p} step={p.steps} env={deckEnv} />
              </motion.div>
            </section>
          ))}
        </main>
      )}
    </div>,
    document.body,
  )
}
