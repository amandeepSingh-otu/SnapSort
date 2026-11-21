import { AlertTriangle, CheckCircle2, Info, X } from 'lucide-react'
import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { FeedbackContext } from '../lib/feedbackContext.js'

// Toasts and confirm dialogs, available anywhere through useFeedback().

const ICONS = { success: CheckCircle2, error: AlertTriangle, info: Info }

export function FeedbackProvider({ children }) {
  const [toasts, setToasts] = useState([])
  const [dialog, setDialog] = useState(null)
  const nextId = useRef(1)

  const dismiss = useCallback((id) => setToasts((ts) => ts.filter((t) => t.id !== id)), [])

  const toast = useCallback((kind, title, text, ms = kind === 'error' ? 7000 : 3800) => {
    const id = nextId.current++
    setToasts((ts) => [...ts.slice(-3), { id, kind, title, text }])
    setTimeout(() => dismiss(id), ms)
  }, [dismiss])

  const confirm = useCallback((opts) => new Promise((resolve) => setDialog({ ...opts, resolve })), [])

  const value = useMemo(() => ({
    success: (title, text) => toast('success', title, text),
    info: (title, text) => toast('info', title, text),
    error: (err, title = 'Something went wrong') => toast('error', title, err?.message || String(err)),
    confirm,
  }), [toast, confirm])

  return (
    <FeedbackContext.Provider value={value}>
      {children}
      <div className="toasts" role="status" aria-live="polite">
        {toasts.map((t) => {
          const Icon = ICONS[t.kind]
          return (
            <div key={t.id} className={`toast ${t.kind}`}>
              <Icon className="t-icon" size={18} />
              <div className="t-body">
                <div className="t-title">{t.title}</div>
                {t.text && <div className="t-text">{t.text}</div>}
              </div>
              <button className="btn ghost icon sm" onClick={() => dismiss(t.id)} aria-label="Dismiss"><X size={14} /></button>
            </div>
          )
        })}
      </div>
      {dialog && <ConfirmDialog {...dialog} onClose={(ok) => { dialog.resolve(ok); setDialog(null) }} />}
    </FeedbackContext.Provider>
  )
}

function ConfirmDialog({ title, message, confirmLabel = 'Confirm', danger, onClose }) {
  const ok = useRef(null)
  useEffect(() => {
    ok.current?.focus()
    const esc = (e) => e.key === 'Escape' && onClose(false)
    window.addEventListener('keydown', esc)
    return () => window.removeEventListener('keydown', esc)
  }, [onClose])
  return (
    <div className="backdrop" onMouseDown={(e) => e.target === e.currentTarget && onClose(false)}>
      <div className="dialog" role="alertdialog" aria-modal="true" aria-labelledby="dlg-title">
        <h3 id="dlg-title">{title}</h3>
        {message && <p>{message}</p>}
        <div className="actions">
          <button className="btn" onClick={() => onClose(false)}>Cancel</button>
          <button ref={ok} className={`btn ${danger ? 'danger' : 'primary'}`} onClick={() => onClose(true)}>{confirmLabel}</button>
        </div>
      </div>
    </div>
  )
}

export function Lightbox({ src, alt, onClose }) {
  useEffect(() => {
    const esc = (e) => e.key === 'Escape' && onClose()
    window.addEventListener('keydown', esc)
    return () => window.removeEventListener('keydown', esc)
  }, [onClose])
  return (
    <div className="backdrop" onClick={onClose}>
      <button className="btn icon lightbox-close" onClick={onClose} aria-label="Close"><X size={16} /></button>
      <div className="lightbox" onClick={(e) => e.stopPropagation()}><img src={src} alt={alt} /></div>
    </div>
  )
}
