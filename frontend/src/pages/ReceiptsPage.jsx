import { ImageUp, Inbox, Receipt, Search, Upload } from 'lucide-react'
import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { api } from '../api.js'
import { useFeedback } from '../lib/feedbackContext.js'
import { EmptyState, Skeleton, StatusBadge } from '../components/ui.jsx'
import { date, money, plural, relative } from '../lib/format.js'
import { isBusy } from '../lib/status.js'
import { useInterval } from '../lib/hooks.js'
import { navigate } from '../lib/router.js'
import ReceiptDetail from './ReceiptDetail.jsx'

const FILTERS = [
  { key: 'all', label: 'All' },
  { key: 'NEEDS_REVIEW', label: 'To review' },
  { key: 'CONFIRMED', label: 'Confirmed' },
  { key: 'FAILED', label: 'Failed' },
]

export default function ReceiptsPage({ selectedId, onCountsChange }) {
  const fb = useFeedback()
  const [receipts, setReceipts] = useState(null)
  const [filter, setFilter] = useState('all')
  const [q, setQ] = useState('')
  const [uploading, setUploading] = useState(0)
  const [dragging, setDragging] = useState(false)
  const fileInput = useRef(null)
  const lastStatus = useRef(new Map())

  const load = useCallback(async () => {
    try {
      const list = await api.listReceipts()
      // Tell the user when a receipt they uploaded has been read
      for (const r of list) {
        const before = lastStatus.current.get(r.id)
        if (before && isBusy(before) && r.status === 'NEEDS_REVIEW') {
          fb.success('Receipt read', `${r.merchantName || 'Receipt'}: ${plural(r.itemCount, 'item')}, ${money(r.total)}`)
        }
        if (before && isBusy(before) && r.status === 'FAILED') fb.error(r.errorMessage, 'Couldn’t read a receipt')
      }
      lastStatus.current = new Map(list.map((r) => [r.id, r.status]))
      setReceipts(list)
      onCountsChange?.(list.filter((r) => r.status === 'NEEDS_REVIEW').length)
    } catch (e) {
      fb.error(e, 'Couldn’t load receipts')
      setReceipts((r) => r ?? [])
    }
  }, [fb, onCountsChange])

  useEffect(() => { load() }, [load])
  useInterval(load, 1500, !!receipts?.some((r) => isBusy(r.status)))

  const upload = useCallback(async (files) => {
    const images = [...files].filter((f) => f.type.startsWith('image/') || /\.(jpe?g|png|webp)$/i.test(f.name))
    if (!images.length) {
      fb.error(new Error('Drop a JPEG, PNG or WebP photo of a receipt'), 'Not an image')
      return
    }
    setUploading((n) => n + images.length)
    let firstId = null
    for (const file of images) {
      try {
        const { id } = await api.uploadReceipt(file)
        lastStatus.current.set(id, 'PROCESSING')
        firstId ??= id
      } catch (e) {
        fb.error(e, `Upload failed: ${file.name}`)
      } finally {
        setUploading((n) => n - 1)
      }
    }
    await load()
    if (firstId) navigate('receipts', firstId)
  }, [fb, load])

  // Drop a photo anywhere on the page
  useEffect(() => {
    let depth = 0
    const hasFiles = (e) => [...(e.dataTransfer?.types || [])].includes('Files')
    const enter = (e) => { if (hasFiles(e)) { depth++; setDragging(true) } }
    const leave = (e) => { if (hasFiles(e) && --depth <= 0) { depth = 0; setDragging(false) } }
    const over = (e) => { if (hasFiles(e)) e.preventDefault() }
    const drop = (e) => {
      if (!hasFiles(e)) return
      e.preventDefault()
      depth = 0
      setDragging(false)
      upload(e.dataTransfer.files)
    }
    window.addEventListener('dragenter', enter)
    window.addEventListener('dragleave', leave)
    window.addEventListener('dragover', over)
    window.addEventListener('drop', drop)
    return () => {
      window.removeEventListener('dragenter', enter)
      window.removeEventListener('dragleave', leave)
      window.removeEventListener('dragover', over)
      window.removeEventListener('drop', drop)
    }
  }, [upload])

  // Paste a screenshot or photo with Ctrl+V
  useEffect(() => {
    const paste = (e) => {
      const files = [...(e.clipboardData?.files || [])]
      if (files.length) upload(files)
    }
    window.addEventListener('paste', paste)
    return () => window.removeEventListener('paste', paste)
  }, [upload])

  const counts = useMemo(() => {
    const c = { all: receipts?.length || 0 }
    for (const r of receipts || []) c[r.status] = (c[r.status] || 0) + 1
    return c
  }, [receipts])

  const shown = useMemo(() => {
    const needle = q.trim().toLowerCase()
    return (receipts || []).filter((r) =>
      (filter === 'all' || r.status === filter)
      && (!needle || (r.merchantName || '').toLowerCase().includes(needle) || String(r.total ?? '').includes(needle)))
  }, [receipts, filter, q])

  return (
    <>
      {dragging && <div className="page-drop-overlay"><div><ImageUp size={20} /> Drop to upload</div></div>}
      <div className="receipts-layout">
        <aside className="receipt-sidebar">
          <div className={`dropzone ${dragging ? 'dragging' : ''}`} role="button" tabIndex={0}
               onClick={() => fileInput.current?.click()}
               onKeyDown={(e) => (e.key === 'Enter' || e.key === ' ') && fileInput.current?.click()}>
            <div className="dz-icon">{uploading ? <Upload size={20} className="spin" /> : <ImageUp size={20} />}</div>
            <strong>{uploading ? `Uploading ${plural(uploading, 'photo')}…` : 'Upload receipt photos'}</strong>
            <small>Drop, paste, or click to choose. JPEG, PNG or WebP up to 15 MB</small>
            <input ref={fileInput} type="file" accept="image/jpeg,image/png,image/webp" multiple hidden
                   onChange={(e) => { upload(e.target.files); e.target.value = '' }} />
          </div>

          <div className="toolbar">
            <label className="search">
              <Search size={15} />
              <input className="input" placeholder="Search merchant or amount" value={q} onChange={(e) => setQ(e.target.value)}
                     aria-label="Search receipts" />
            </label>
          </div>
          <div className="filter-chips" role="group" aria-label="Filter by status">
            {FILTERS.map((f) => (
              <button key={f.key} className="chip-btn" aria-pressed={filter === f.key} onClick={() => setFilter(f.key)}>
                {f.label}<span className="n">{counts[f.key] || 0}</span>
              </button>
            ))}
          </div>

          <div className="receipt-list">
            {receipts === null && [0, 1, 2, 3].map((i) => <Skeleton key={i} h={62} style={{ borderRadius: 12 }} />)}
            {receipts?.length === 0 && (
              <EmptyState icon={Receipt} title="No receipts yet">Upload a photo of a receipt and SnapSort will read every line and sort it into your categories.</EmptyState>
            )}
            {receipts?.length > 0 && shown.length === 0 && <p className="muted" style={{ padding: 12 }}>No receipts match.</p>}
            {shown.map((r, i) => (
              <button key={r.id} className="receipt-row" aria-current={selectedId === r.id}
                      style={{ animationDelay: `${Math.min(i, 10) * 25}ms` }}
                      onClick={() => navigate('receipts', r.id)}>
                <div className="thumb"><Receipt size={18} /></div>
                <div style={{ minWidth: 0 }}>
                  <div className="title">{r.merchantName || (isBusy(r.status) ? 'Reading receipt…' : 'Unknown merchant')}</div>
                  <div className="meta">
                    <span>{r.purchaseDate ? date(r.purchaseDate) : relative(r.createdAt)}</span>
                    {r.itemCount > 0 && <span>· {plural(r.itemCount, 'item')}</span>}
                  </div>
                </div>
                <div className="amount">
                  <span className="num">{r.total != null ? money(r.total) : ''}</span>
                  <StatusBadge status={r.status} />
                </div>
              </button>
            ))}
          </div>
        </aside>

        <section className="card" style={{ minHeight: 420 }}>
          {selectedId ? (
            <ReceiptDetail key={selectedId} id={selectedId} onChanged={load} />
          ) : (
            <EmptyState icon={Inbox} title="Select a receipt"
                        action={<button className="btn primary" onClick={() => fileInput.current?.click()}><Upload size={15} /> Upload a photo</button>}>
              Pick a receipt on the left to review its items, or drop a new photo anywhere on this page.
            </EmptyState>
          )}
        </section>
      </div>
    </>
  )
}
