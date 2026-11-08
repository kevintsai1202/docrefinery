import { describe, expect, it } from 'vitest'
import type { Chunk, DocTable } from '@/lib/admin'
import { tablesForChunk, tidyGrid } from './chunkTables'

const t = (id: string, pageNo: number, blockId: string, title: string): DocTable => ({ id, pageNo, blockId, title, unit: null, factCount: 0 })
const c = (blockIds: string[], pageFrom: number, headingPath: string[] = []): Chunk => ({
  id: 'c',
  ordinal: 0,
  kind: 'TEXT',
  headingPath,
  pageFrom,
  pageTo: pageFrom,
  blockIds,
  content: '',
})

/** 切塊找所屬表格：區塊 id＋頁碼；沒有時用標題比對；格子整理。 */
describe('tablesForChunk', () => {
  const tables = [t('a', 1, '#/tables/0', '表2 青年勞工現職工作曾獲加薪情形'), t('b', 6, '#/tables/0', '表18 打工情形')]
  it('區塊 id 相同但頁碼不同的不算', () => {
    expect(tablesForChunk(c(['#/tables/0'], 6), tables).map((x) => x.id)).toEqual(['b'])
  })
  it('附註切塊依標題找到同頁表格', () => {
    expect(tablesForChunk(c(['#/texts/2'], 1, ['表2 青年勞工現職工作曾獲加薪情形']), tables).map((x) => x.id)).toEqual(['a'])
    expect(tablesForChunk(c(['#/texts/2'], 2, ['表2 青年勞工現職工作曾獲加薪情形']), tables)).toEqual([])
  })
  it('格子拿掉全空的列與欄', () => {
    expect(tidyGrid([['', 'a', ''], ['', '', ''], ['', '1', '']])).toEqual([['a'], ['1']])
    // 跨欄標題只留第一格；重複的數字不動
    expect(tidyGrid([['標題', '標題', '標題'], ['1.0', '1.0', '2']])).toEqual([['標題', '', ''], ['1.0', '1.0', '2']])
  })
})

import { medianCenter } from '@/features/vectors/VectorScene'

/** 向量畫面中心取中位數：離群點不影響。 */
describe('medianCenter', () => {
  it('離群點不把中心拉走', () => {
    const pts = [0, 0.1, 0.2, 0.3, 5].map((x) => ({ x, y: x, z: 0 }))
    expect(medianCenter(pts)).toEqual([0.2, 0.2, 0])
    expect(medianCenter([])).toEqual([0, 0, 0])
  })
})
