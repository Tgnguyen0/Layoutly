// Hộp thoại promise-based thay cho window.prompt / window.confirm.
//   const name = await dialogs.prompt({ title, label, defaultValue })   // string | null
//   const ok   = await dialogs.confirm({ title, message, tone: 'danger' }) // boolean
// <DialogHost /> (mount một lần trong main.jsx) là nơi thực sự vẽ hộp thoại.

let handler = null
let sequence = 0

export function registerDialogHandler(next) {
  handler = next
  return () => { if (handler === next) handler = null }
}

function open(request) {
  return new Promise(resolve => {
    if (!handler) {
      // Chưa mount DialogHost: rơi về hộp thoại gốc của trình duyệt để không mất thao tác.
      if (request.kind === 'prompt') resolve(window.prompt(request.title, request.defaultValue ?? ''))
      else resolve(window.confirm([request.title, request.message].filter(Boolean).join('\n')))
      return
    }
    handler({ ...request, id: ++sequence, resolve })
  })
}

export const dialogs = {
  prompt: options => open({ kind: 'prompt', ...options }),
  confirm: options => open({ kind: 'confirm', ...options }),
}
