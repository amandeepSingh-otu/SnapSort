import { AlertCircle, CheckCircle2, ChevronDown, Clock, Loader2, Pencil } from 'lucide-react'
import { useEffect, useRef, useState } from 'react'
import { colorOf, UNCATEGORIZED } from '../lib/palette.js'

const STATUS = {
  UPLOADED: { label: 'Uploading', icon: Loader2, spin: true },
  PROCESSING: { label: 'Reading', icon: Loader2, spin: true },
  NEEDS_REVIEW: { label: 'Needs review', icon: Clock },
  CONFIRMED: { label: 'Confirmed', icon: CheckCircle2 },
  FAILED: { label: 'Failed', icon: AlertCircle },
}

/** Status always shows icon + label, never color alone. */
export function StatusBadge({ status }) {
  const s = STATUS[status] || { label: status, icon: Clock }
  const Icon = s.icon
  return (
    <span className={`badge ${status}`}>
      <Icon size={12} className={s.spin ? 'spin' : undefined} />
      {s.label}
    </span>
  )
}

export function EmptyState({ icon: Icon, title, children, action }) {
  return (
    <div className="empty">
      <div className="empty-icon"><Icon size={26} /></div>
      <h3>{title}</h3>
      {children && <p>{children}</p>}
      {action}
    </div>
  )
}

export function Skeleton({ h = 16, w = '100%', style }) {
  return <div className="skeleton" style={{ height: h, width: w, ...style }} />
}

/** Click to edit; Enter or blur saves, Escape cancels. */
export function EditableText({ value, onSave, type = 'text', placeholder = 'Add', format = (v) => v, label, inputMode }) {
  const [editing, setEditing] = useState(false)
  const [draft, setDraft] = useState(value ?? '')
  const input = useRef(null)
  useEffect(() => { if (editing) input.current?.select() }, [editing])

  const commit = async () => {
    setEditing(false)
    const next = String(draft).trim()
    if (next === String(value ?? '') || next === '') return
    try { await onSave(next) } catch { setDraft(value ?? '') }
  }

  if (editing) {
    return (
      <input
        ref={input} className="inline-input" type={type} value={draft} aria-label={label} inputMode={inputMode}
        step={type === 'number' ? '0.01' : undefined}
        onChange={(e) => setDraft(e.target.value)} onBlur={commit}
        onKeyDown={(e) => {
          if (e.key === 'Enter') e.currentTarget.blur()
          if (e.key === 'Escape') { setDraft(value ?? ''); setEditing(false) }
        }}
      />
    )
  }
  return (
    <button type="button" className="editable" title={`Edit ${label || ''}`.trim()}
            onClick={() => { setDraft(value ?? ''); setEditing(true) }}>
      <span className={value == null || value === '' ? 'muted' : undefined}>
        {value == null || value === '' ? placeholder : format(value)}
      </span>
      <Pencil size={12} className="pen" />
    </button>
  )
}

export function CategorySelect({ categories, value, onChange, disabled }) {
  const current = categories.find((c) => c.id === value)
  return (
    <span className={`cat-select ${current ? '' : 'unset'}`}>
      <span className="dot" style={{ background: current ? colorOf(current) : 'transparent', border: current ? 0 : `1.5px dashed ${UNCATEGORIZED}` }} />
      <select className="select" value={value ?? ''} disabled={disabled} aria-label="Category"
              onChange={(e) => onChange(Number(e.target.value))}>
        <option value="" disabled>Pick a category…</option>
        {categories.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
      </select>
      <ChevronDown size={14} className="chev" />
    </span>
  )
}

/** Similarity of the nearest example, shown as a short meter + number (not color alone). */
// threshold comes from the backend (SNAPSORT_SIMILARITY_THRESHOLD). "Strong" is the top third of the range above it.
export function Confidence({ value, threshold }) {
  if (value == null) return <span className="muted">—</span>
  const pct = Math.max(0, Math.min(1, value))
  const level = value >= threshold + (1 - threshold) / 3 ? 'high' : value >= threshold ? 'mid' : 'low'
  const words = { high: 'Strong match', mid: 'Likely match', low: 'Weak match, check it' }
  return (
    <div className="confidence" title={`${words[level]} (similarity ${value.toFixed(2)})`}>
      <div className="track"><div className={`fill ${level}`} style={{ width: `${pct * 100}%` }} /></div>
      <span>{value.toFixed(2)}</span>
    </div>
  )
}
