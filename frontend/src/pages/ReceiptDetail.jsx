import { AlertTriangle, Check, Maximize2, RotateCcw, Sparkles, Tags, Trash2 } from 'lucide-react'
import { useCallback, useEffect, useState } from 'react'
import { api } from '../api.js'
import { Lightbox } from '../components/feedback.jsx'
import { useFeedback } from '../lib/feedbackContext.js'
import { CategorySelect, Confidence, EditableText, Skeleton, StatusBadge } from '../components/ui.jsx'
import { date, money, plural } from '../lib/format.js'
import { isBusy } from '../lib/status.js'
import { useHotkey, useInterval } from '../lib/hooks.js'
import { navigate } from '../lib/router.js'

export default function ReceiptDetail({ id, onChanged }) {
  const fb = useFeedback()
  const [data, setData] = useState(null)
  const [cats, setCats] = useState([])
  const [img, setImg] = useState(null)
  const [zoom, setZoom] = useState(false)
  const [flash, setFlash] = useState(null)
  const [busy, setBusy] = useState(false)

  const load = useCallback(() => api.getReceipt(id).then(setData).catch((e) => {
    fb.error(e, 'Couldn’t load the receipt')
    if (e.status === 404) navigate('receipts')
  }), [id, fb])

  useEffect(() => {
    load()
    api.listCategories().then((c) => setCats(c.categories)).catch((e) => fb.error(e))
    let url
    api.imageUrl(id).then((u) => { url = u; setImg(u) }).catch(() => setImg(null))
    return () => url && URL.revokeObjectURL(url)
  }, [id, load, fb])

  const r = data?.receipt
  useInterval(load, 1200, !!r && isBusy(r.status))

  // When processing finishes, refresh the list too
  const status = r?.status
  useEffect(() => { if (status && !isBusy(status)) onChanged() }, [status, onChanged])

  const run = async (fn, success, rethrow = false) => {
    setBusy(true)
    try {
      await fn()
      if (success) fb.success(...success)
      await load()
      onChanged()
    } catch (e) {
      fb.error(e)
      if (rethrow) throw e
    } finally {
      setBusy(false)
    }
  }

  const confirm = () => run(() => api.confirmReceipt(id), ['Receipt confirmed', 'It now counts in your insights.'])
  useHotkey('c', confirm, status === 'NEEDS_REVIEW' && !busy)

  const remove = async () => {
    const ok = await fb.confirm({
      title: 'Delete this receipt?', danger: true, confirmLabel: 'Delete',
      message: 'The photo and all its items are removed. Examples it taught your categories are kept.',
    })
    if (!ok) return
    try {
      await api.deleteReceipt(id)
      fb.success('Receipt deleted')
      onChanged()
      navigate('receipts')
    } catch (e) { fb.error(e) }
  }

  const setCategory = async (item, categoryId) => {
    const cat = cats.find((c) => c.id === categoryId)
    // Optimistic: update the row right away
    setData((d) => ({ ...d, items: d.items.map((it) => it.id === item.id ? { ...it, categoryId, needsReview: false } : it) }))
    try {
      await api.editItem(item.id, { categoryId })
      setFlash(item.id)
      setTimeout(() => setFlash(null), 1000)
      fb.success(`Learned: ${cat?.name}`, `“${item.normalizedName || item.rawText}” is now an example, so similar items match next time.`)
      await load()
    } catch (e) {
      fb.error(e)
      load()
    }
  }

  const saveReceipt = (field) => (value) => run(() => api.editReceipt(id, { [field]: value }), null, true)
  const saveItem = (item, field) => (value) => run(() => api.editItem(item.id, { [field]: value }), null, true)

  if (!data) {
    return (
      <div className="detail">
        <Skeleton h={340} />
        <div style={{ display: 'grid', gap: 12 }}><Skeleton h={30} w="60%" /><Skeleton h={64} /><Skeleton h={220} /></div>
      </div>
    )
  }

  const reading = isBusy(r.status)
  const locked = r.status === 'CONFIRMED'
  const toReview = data.items.filter((it) => it.needsReview).length
  const itemsSum = data.items.reduce((s, it) => s + Number(it.lineTotal || 0), 0)

  return (
    <div className="detail">
      <div>
        <div className={`photo ${reading ? 'scanning' : ''}`} onClick={() => img && setZoom(true)}>
          {img ? <img src={img} alt="Receipt photo" /> : <Skeleton h="100%" />}
          {img && <span className="zoom-hint"><Maximize2 size={12} /> Zoom</span>}
        </div>
        {(r.extractionMs || r.extractionModel) && (
          <p className="hint" style={{ marginTop: 8 }}>
            {r.extractionModel && <>Read by <span className="mono">{r.extractionModel}</span></>}
            {r.extractionMs != null && <> in {(r.extractionMs / 1000).toFixed(1)} s</>}
          </p>
        )}
      </div>

      <div style={{ minWidth: 0 }}>
        <div className="detail-head">
          <div>
            <h2>
              {reading ? 'Reading receipt…' : (
                <EditableText value={r.merchantName} placeholder="Add merchant" label="merchant" onSave={saveReceipt('merchant')} />
              )}
              <StatusBadge status={r.status} />
            </h2>
            <p className="secondary" style={{ marginTop: 4 }}>
              {reading ? 'The model is reading every line. This usually takes a few seconds.'
                : `${plural(data.items.length, 'item')}${toReview ? `, ${toReview} to check` : ''}`}
            </p>
          </div>
        </div>

        {!reading && (
          <div className="facts">
            <div className="fact"><span>Date</span><div className="value">
              <EditableText type="date" value={r.purchaseDate} placeholder="Add date" label="date" format={date} onSave={saveReceipt('date')} />
            </div></div>
            <div className="fact"><span>Subtotal</span><div className="value num">
              <EditableText type="number" inputMode="decimal" value={r.subtotal} placeholder="—" label="subtotal" format={money} onSave={saveReceipt('subtotal')} />
            </div></div>
            <div className="fact"><span>Tax</span><div className="value num">
              <EditableText type="number" inputMode="decimal" value={r.tax} placeholder="—" label="tax" format={money} onSave={saveReceipt('tax')} />
            </div></div>
            <div className="fact total"><span>Total</span><div className="value num">
              <EditableText type="number" inputMode="decimal" value={r.total} placeholder="—" label="total" format={money} onSave={saveReceipt('total')} />
            </div></div>
          </div>
        )}

        {r.status === 'FAILED' && (
          <div className="callout critical">
            <AlertTriangle size={16} />
            <div className="grow"><b>Couldn&rsquo;t read this receipt.</b> {r.errorMessage}</div>
            <button className="btn sm" disabled={busy} onClick={() => run(() => api.retryReceipt(id), ['Reading it again'])}>
              <RotateCcw size={13} /> Retry
            </button>
          </div>
        )}
        {r.totalsMatch === false && !reading && (
          <div className="callout warning">
            <AlertTriangle size={16} />
            <div className="grow">The items add up to <b>{money(itemsSum)}</b>, which doesn&rsquo;t match the receipt. A line may be misread: check prices against the photo.</div>
          </div>
        )}
        {!reading && cats.length === 0 && r.status !== 'FAILED' && (
          <div className="callout info">
            <Tags size={16} />
            <div className="grow">You have no categories yet, so items can&rsquo;t be sorted.</div>
            <button className="btn sm" onClick={() => navigate('categories')}>Create categories</button>
          </div>
        )}
        {!reading && toReview > 0 && cats.length > 0 && !locked && (
          <div className="callout info">
            <Sparkles size={16} />
            <div className="grow">Highlighted items were weak matches. Pick the right category and SnapSort learns from it.</div>
          </div>
        )}

        {reading ? (
          <div style={{ display: 'grid', gap: 10 }}>{[0, 1, 2, 3].map((i) => <Skeleton key={i} h={36} />)}</div>
        ) : data.items.length > 0 && (
          <div style={{ overflowX: 'auto' }}>
            <table className="items">
              <thead>
                <tr><th>Item</th><th>Category</th><th className="hide-sm">Match</th><th style={{ textAlign: 'right' }}>Price</th></tr>
              </thead>
              <tbody>
                {data.items.map((it) => (
                  <tr key={it.id} className={`${it.needsReview ? 'review' : ''} ${flash === it.id ? 'flash' : ''}`}>
                    <td>
                      <div className="item-name">
                        {locked ? (it.normalizedName || it.rawText)
                          : <EditableText value={it.normalizedName} placeholder={it.rawText} label="item name" onSave={saveItem(it, 'normalizedName')} />}
                      </div>
                      <div className="item-raw">{it.rawText}{Number(it.quantity) !== 1 && ` × ${Number(it.quantity)}`}</div>
                    </td>
                    <td><CategorySelect categories={cats} value={it.categoryId} disabled={locked} onChange={(cid) => setCategory(it, cid)} /></td>
                    <td className="hide-sm"><Confidence value={it.similarity} threshold={data.similarityThreshold} /></td>
                    <td className="price">
                      {locked ? money(it.lineTotal)
                        : <EditableText type="number" inputMode="decimal" value={it.lineTotal} label="price" format={money} onSave={saveItem(it, 'lineTotal')} />}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}

        <div className="detail-actions">
          <div className="left">
            <button className="btn danger sm" onClick={remove} disabled={busy}><Trash2 size={14} /> Delete</button>
            {r.status === 'NEEDS_REVIEW' && (
              <button className="btn ghost sm" disabled={busy} onClick={() => run(() => api.retryReceipt(id), ['Reading it again'])}>
                <RotateCcw size={14} /> Re-read
              </button>
            )}
          </div>
          <div className="right">
            {r.status === 'NEEDS_REVIEW' && (
              <>
                <span className="hint">Press <span className="kbd">C</span></span>
                <button className="btn good" onClick={confirm} disabled={busy}><Check size={15} /> Confirm receipt</button>
              </>
            )}
            {locked && <span className="hint">Confirmed receipts are read-only and count in Insights.</span>}
          </div>
        </div>
      </div>
      {zoom && img && <Lightbox src={img} alt="Receipt photo" onClose={() => setZoom(false)} />}
    </div>
  )
}
