// 測試共用設定：jest-dom 斷言；每個測試後清掉渲染的 DOM（未開 vitest globals，Testing Library 不會自動清）
import '@testing-library/jest-dom/vitest'
import { cleanup } from '@testing-library/react'
import { afterEach } from 'vitest'

afterEach(() => cleanup())
