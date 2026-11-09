import { fireEvent, render, screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import type { Topic } from '@/lib/api'
import { TopicsEditor } from './TopicsEditor'

const t = (name: string, source = 'USER'): Topic => ({ name, description: null, source })

/** 議題編輯：移除、新增（去空白、不重複、不可用「其他」）、加入建議。 */
describe('TopicsEditor', () => {
  it('移除議題', () => {
    const onChange = vi.fn()
    render(<TopicsEditor topics={[t('交通'), t('教育')]} onChange={onChange} />)
    fireEvent.click(screen.getByRole('button', { name: '移除 交通' }))
    expect(onChange).toHaveBeenCalledWith([t('教育')])
  })

  it('新增議題：去空白、Enter 送出', () => {
    const onChange = vi.fn()
    render(<TopicsEditor topics={[t('交通')]} onChange={onChange} />)
    const input = screen.getByLabelText('新增議題')
    fireEvent.change(input, { target: { value: '  就業  ' } })
    fireEvent.keyDown(input, { key: 'Enter' })
    expect(onChange).toHaveBeenCalledWith([t('交通'), t('就業')])
  })

  it('重複或「其他」不新增並提示', () => {
    const onChange = vi.fn()
    render(<TopicsEditor topics={[t('交通')]} onChange={onChange} />)
    const input = screen.getByLabelText('新增議題')
    fireEvent.change(input, { target: { value: '交通' } })
    fireEvent.keyDown(input, { key: 'Enter' })
    expect(screen.getByText('已經有「交通」')).toBeTruthy()
    fireEvent.change(input, { target: { value: '其他' } })
    fireEvent.keyDown(input, { key: 'Enter' })
    expect(screen.getByText('「其他」保留給不屬於任何議題的內容')).toBeTruthy()
    expect(onChange).not.toHaveBeenCalled()
  })

  it('建議清單：點了加入，已加入的不再顯示', () => {
    const onChange = vi.fn()
    render(<TopicsEditor topics={[t('交通')]} onChange={onChange} suggestions={[t('交通', 'AI'), t('長照', 'AI')]} />)
    expect(screen.queryByRole('button', { name: '加入 交通' })).toBeNull()
    fireEvent.click(screen.getByRole('button', { name: '加入 長照' }))
    expect(onChange).toHaveBeenCalledWith([t('交通'), t('長照', 'AI')])
  })
})
