import { useEffect, useId, useRef, useState } from 'react'
import { registerDialogHandler } from '../lib/dialogs.js'
import '../styles/dialogs.css'

export default function DialogHost() {
  const [queue, setQueue] = useState([])
  useEffect(() => registerDialogHandler(request => setQueue(items => [...items, request])), [])
  const current = queue[0]
  if (!current) return null
  return <DialogView
    key={current.id}
    request={current}
    onDone={value => { current.resolve(value); setQueue(items => items.slice(1)) }}
  />
}

function DialogView({ request, onDone }) {
  const {
    kind, title, message, label, hint, placeholder, tone, multiline, maxLength, validate,
    defaultValue = '', required = true, confirmLabel = 'Xác nhận', cancelLabel = 'Hủy',
  } = request
  const isPrompt = kind === 'prompt'
  const cancelResult = isPrompt ? null : false
  const id = useId()
  const dialogRef = useRef(null)
  const fieldRef = useRef(null)
  const cancelRef = useRef(null)
  const confirmRef = useRef(null)
  const finished = useRef(false)
  const pressedBackdrop = useRef(false)
  const [value, setValue] = useState(defaultValue ?? '')
  const [error, setError] = useState('')

  useEffect(() => {
    const dialog = dialogRef.current
    if (!dialog.open) dialog.showModal()
    if (isPrompt) { fieldRef.current?.focus(); fieldRef.current?.select() }
    else (tone === 'danger' ? cancelRef : confirmRef).current?.focus()
  }, [])

  function finish(result) {
    if (finished.current) return
    finished.current = true
    onDone(result)
  }

  function submit(event) {
    event.preventDefault()
    if (!isPrompt) return finish(true)
    const text = value.trim()
    const problem = required && !text ? (request.requiredMessage || 'Nhập nội dung trước khi tiếp tục.') : (text && validate ? validate(text) : '')
    if (problem) { setError(problem); fieldRef.current?.focus(); return }
    finish(text)
  }

  const fieldId = id + '-field'
  const describedBy = [message && id + '-message', error ? id + '-error' : hint && id + '-hint'].filter(Boolean).join(' ') || undefined
  const fieldProps = {
    id: fieldId,
    ref: fieldRef,
    value,
    placeholder,
    maxLength,
    'aria-invalid': error ? 'true' : undefined,
    'aria-describedby': describedBy,
    onChange: event => { setValue(event.target.value); if (error) setError('') },
  }

  return <dialog
    ref={dialogRef}
    className={'ly-dialog' + (tone === 'danger' ? ' is-danger' : '')}
    role={isPrompt ? 'dialog' : 'alertdialog'}
    aria-labelledby={id + '-title'}
    aria-describedby={!isPrompt && message ? id + '-message' : undefined}
    onCancel={event => { event.preventDefault(); finish(cancelResult) }}
    onMouseDown={event => { pressedBackdrop.current = event.target === event.currentTarget }}
    onClick={event => { if (pressedBackdrop.current && event.target === event.currentTarget) finish(cancelResult) }}
  >
    <form className="ly-dialog-panel" onSubmit={submit} noValidate>
      <h2 id={id + '-title'}>{title}</h2>
      {message && <p id={id + '-message'} className="ly-dialog-message">{message}</p>}
      {isPrompt && <div className="ly-dialog-field">
        <label htmlFor={fieldId}>{label || title}</label>
        {multiline
          ? <textarea rows={4} {...fieldProps} onKeyDown={event => { if (event.key === 'Enter' && (event.ctrlKey || event.metaKey)) event.currentTarget.form.requestSubmit() }} />
          : <input type="text" autoComplete="off" spellCheck="false" {...fieldProps} />}
        {error
          ? <span id={id + '-error'} className="ly-dialog-error" role="alert">{error}</span>
          : hint && <span id={id + '-hint'} className="ly-dialog-hint">{hint}</span>}
      </div>}
      <div className="ly-dialog-actions">
        <button type="button" ref={cancelRef} className="ly-dialog-button" onClick={() => finish(cancelResult)}>{cancelLabel}</button>
        <button type="submit" ref={confirmRef} className="ly-dialog-button ly-dialog-button-primary">{confirmLabel}</button>
      </div>
    </form>
  </dialog>
}
