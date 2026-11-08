import { describe, expect, it } from 'vitest'
import type { Project } from '@/lib/api'
import { resolveProject } from './useCurrentProject'

const p = (id: string, topics = 0): Project => ({
  id,
  name: id,
  domain: null,
  createdAt: '2026-11-09T00:00:00Z',
  topics: Array.from({ length: topics }, (_, i) => ({ name: `t${i}` }) as Project['topics'][number]),
})

/** 目前專案的決定順序：路徑 → ?project= → 記住的 → 第一個有議題的。 */
describe('resolveProject', () => {
  const list = [p('a'), p('b', 2), p('c')]
  it('路徑優先', () => expect(resolveProject(list, 'c', 'a', 'a')).toBe('c'))
  it('路徑不存在時用 ?project=', () => expect(resolveProject(list, 'zz', 'a', 'c')).toBe('a'))
  it('都沒有時用記住的', () => expect(resolveProject(list, undefined, null, 'c')).toBe('c'))
  it('最後取第一個有議題的', () => expect(resolveProject(list, undefined, null, null)).toBe('b'))
  it('沒有專案回 null', () => expect(resolveProject([], 'a', null, null)).toBeNull())
})
