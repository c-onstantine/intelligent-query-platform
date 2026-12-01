import { ElMessageBox } from 'element-plus'

export async function confirmAction(message, title = '确认操作', confirmText = '确定') {
  try {
    await ElMessageBox.confirm(message, title, {
      type: 'warning',
      confirmButtonText: confirmText,
      cancelButtonText: '取消'
    })
    return true
  } catch {
    return false
  }
}

export function confirmDelete(message) {
  return confirmAction(message, '删除确认', '删除')
}
