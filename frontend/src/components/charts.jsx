import { useEffect, useRef, useState } from 'react'
import { money, moneyCompact, monthLabel } from '../lib/format.js'

/**
 * Horizontal bars, sorted by amount. Each row is labeled by name and value, so the category color
 * (which follows the category everywhere in the app) is never the only way to tell rows apart.
 */
export function BarList({ rows, onHover }) {
  const max = Math.max(...rows.map((r) => Number(r.amount)), 0) || 1
  const total = rows.reduce((s, r) => s + Number(r.amount), 0) || 1
  return (
    <div className="barlist">
      {rows.map((r) => (
        <div key={r.key} className="barlist-row" onMouseEnter={() => onHover?.(r.key)} onMouseLeave={() => onHover?.(null)}
             title={`${r.label}: ${money(r.amount)} (${Math.round((Number(r.amount) / total) * 100)}%)`}>
          <div className="name"><i className="dot" style={{ background: r.color }} /><span>{r.label}</span></div>
          <div className="track"><div className="bar" style={{ width: `${(Number(r.amount) / max) * 100}%`, background: r.color }} /></div>
          <div className="amt">{money(r.amount)}<small>{r.sub}</small></div>
        </div>
      ))}
    </div>
  )
}

/** Monthly totals as columns, one hue. Hovering a column (its whole slot is the hit target) shows a tooltip. */
export function MonthColumns({ months }) {
  const [hover, setHover] = useState(null)
  const box = useRef(null)
  const W = useWidth(box), H = 240, padL = 52, padB = 26, padT = 10
  const max = niceMax(Math.max(...months.map((m) => Number(m.amount)), 0))
  const plotW = W - padL, plotH = H - padB - padT
  const slot = plotW / Math.max(months.length, 1)
  const barW = Math.min(44, slot * 0.62)
  const y = (v) => padT + plotH - (Number(v) / max) * plotH
  const ticks = [0, 0.25, 0.5, 0.75, 1].map((f) => f * max)
  const h = hover == null ? null : months[hover]

  return (
    <div className="columns chart-wrap" ref={box}>
      {W > 0 && <svg width={W} height={H} viewBox={`0 0 ${W} ${H}`} role="img" aria-label="Spending by month">
        {ticks.map((t) => (
          <g key={t}>
            <line className="gridline" x1={padL} x2={W} y1={y(t)} y2={y(t)} />
            <text className="axis-label" x={padL - 8} y={y(t) + 4} textAnchor="end">{moneyCompact(t)}</text>
          </g>
        ))}
        {months.map((m, i) => {
          const x = padL + i * slot + (slot - barW) / 2
          const top = y(m.amount)
          const height = Math.max(0, padT + plotH - top)
          return (
            <g key={m.month} className={`col-group ${hover != null && hover !== i ? 'dim' : ''}`}
               onMouseEnter={() => setHover(i)} onMouseLeave={() => setHover(null)}>
              <rect className="col-hit" x={padL + i * slot} y={padT} width={slot} height={plotH} />
              <path className="col" d={roundedTop(x, top, barW, height, Math.min(4, height))} />
              <text className="axis-label" x={x + barW / 2} y={H - 8} textAnchor="middle">{monthLabel(m.month)}</text>
            </g>
          )
        })}
      </svg>}
      {h && (
        <div className="tooltip" style={{
          left: padL + hover * slot + slot / 2 + 20,
          top: y(h.amount) + 12,
        }}>
          {monthLabel(h.month, true)}<b>{money(h.amount)}</b>{h.receipts} receipt{h.receipts === 1 ? '' : 's'}
        </div>
      )}
    </div>
  )
}

function niceMax(v) {
  if (v <= 0) return 10
  const exp = 10 ** Math.floor(Math.log10(v))
  const f = v / exp
  return (f <= 1 ? 1 : f <= 2 ? 2 : f <= 2.5 ? 2.5 : f <= 5 ? 5 : 10) * exp
}

/** A bar with rounded top corners, square at the baseline. */
function roundedTop(x, y, w, h, r) {
  if (h <= 0) return ''
  return `M${x},${y + h} V${y + r} Q${x},${y} ${x + r},${y} H${x + w - r} Q${x + w},${y} ${x + w},${y + r} V${y + h} Z`
}

/** Pixel width of an element, kept up to date as it resizes, so charts draw at real size (text stays 11px). */
function useWidth(ref) {
  const [w, setW] = useState(0)
  useEffect(() => {
    const el = ref.current
    if (!el) return
    const ro = new ResizeObserver(([e]) => setW(Math.floor(e.contentRect.width)))
    ro.observe(el)
    return () => ro.disconnect()
  }, [ref])
  return w
}
