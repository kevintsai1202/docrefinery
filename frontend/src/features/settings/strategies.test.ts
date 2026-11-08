import { describe, expect, it } from 'vitest'
import { copyStrategy, parseStrategies, removeStrategy, serialize, setField, usedBy } from './strategies'

const json = `{
  "precise": {"label": "精準查數字", "filter": "RERANK_JEV", "jevThreshold": 0.3, "rerankKeep": 15, "expansion": "CHUNK", "custom": {"x": 1}},
  "trend": {"label": "跨文件趨勢", "filter": "RERANK", "perDocument": 5}
}`

/** 策略編輯的純邏輯：改欄位保留不認得的欄位、清空改用預設、複製與刪除的檢查。 */
describe('strategies', () => {
  it('改欄位保留其他欄位與其他策略', () => {
    const next = setField(parseStrategies(json), 'precise', 'rerankKeep', 20)
    expect(next.precise).toEqual({ label: '精準查數字', filter: 'RERANK_JEV', jevThreshold: 0.3, rerankKeep: 20, expansion: 'CHUNK', custom: { x: 1 } })
    expect(next.trend).toEqual(parseStrategies(json).trend)
  })

  it('清空欄位＝刪除（改用預設）；往返序列化不變', () => {
    const all = parseStrategies(json)
    expect('perDocument' in setField(all, 'trend', 'perDocument', '').trend).toBe(false)
    expect(parseStrategies(serialize(all))).toEqual(all)
  })

  it('複製：新名稱檢查、標籤加複本', () => {
    const all = parseStrategies(json)
    expect(copyStrategy(all, 'precise', 'precise-2')['precise-2']).toMatchObject({ label: '精準查數字（複本）', rerankKeep: 15 })
    expect(() => copyStrategy(all, 'precise', 'trend')).toThrow('已有')
    expect(() => copyStrategy(all, 'precise', '中文')).toThrow('名稱')
  })

  it('仍被問題類型使用的策略不能刪', () => {
    const all = parseStrategies(json)
    const byType = { FACT: 'precise', TREND: 'trend' }
    expect(usedBy(byType, 'trend')).toEqual(['TREND'])
    expect(() => removeStrategy(all, 'trend', byType)).toThrow('TREND')
    expect(Object.keys(removeStrategy(all, 'trend', { FACT: 'precise' }))).toEqual(['precise'])
  })
})
