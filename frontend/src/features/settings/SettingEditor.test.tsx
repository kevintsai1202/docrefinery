import { fireEvent, render, screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import type { Setting } from '@/lib/admin'
import { SettingEditor } from './SettingEditor'

const base: Setting = {
  key: 'k',
  group: 'g',
  label: '上限',
  description: '',
  effect: '',
  type: 'INT',
  value: '10',
  defaultValue: '10',
  source: 'DEFAULT',
  projectOverridable: true,
  min: 1,
  max: 100,
  options: [],
}

/** 設定值的直接編輯：雙擊進入編輯、Enter 儲存、Esc 取消；值沒變不儲存；清單可移除與新增。 */
describe('SettingEditor', () => {
  it('雙擊編輯數字，Enter 儲存', () => {
    const onSave = vi.fn()
    render(<SettingEditor setting={base} onSave={onSave} />)
    fireEvent.doubleClick(screen.getByTitle('雙擊編輯'))
    const input = screen.getByLabelText('上限')
    fireEvent.change(input, { target: { value: '20' } })
    fireEvent.keyDown(input, { key: 'Enter' })
    expect(onSave).toHaveBeenCalledWith('20')
  })

  it('Esc 取消、值沒變不儲存', () => {
    const onSave = vi.fn()
    render(<SettingEditor setting={base} onSave={onSave} />)
    fireEvent.doubleClick(screen.getByTitle('雙擊編輯'))
    fireEvent.change(screen.getByLabelText('上限'), { target: { value: '99' } })
    fireEvent.keyDown(screen.getByLabelText('上限'), { key: 'Escape' })
    expect(onSave).not.toHaveBeenCalled()
    fireEvent.doubleClick(screen.getByTitle('雙擊編輯'))
    fireEvent.blur(screen.getByLabelText('上限'))
    expect(onSave).not.toHaveBeenCalled()
  })

  it('清單：移除與新增', () => {
    const onSave = vi.fn()
    render(<SettingEditor setting={{ ...base, type: 'STRING_LIST', value: 'region,sex' }} onSave={onSave} />)
    fireEvent.click(screen.getByLabelText('移除 sex'))
    expect(onSave).toHaveBeenLastCalledWith('region')
    fireEvent.click(screen.getByLabelText('新增'))
    const input = screen.getByLabelText('新增項目')
    fireEvent.change(input, { target: { value: 'age' } })
    fireEvent.keyDown(input, { key: 'Enter' })
    expect(onSave).toHaveBeenLastCalledWith('region,sex,age')
  })
})
