import { BarChart3, CalendarRange, Clock, Download, PieChart, Receipt, ShoppingBag, Store, Table2, Wallet } from 'lucide-react'
import { useEffect, useMemo, useState } from 'react'
import { api } from '../api.js'
import { BarList, MonthColumns } from '../components/charts.jsx'
import { useFeedback } from '../lib/feedbackContext.js'
import { EmptyState, Skeleton } from '../components/ui.jsx'
import { isoDate, money, monthLabel, plural } from '../lib/format.js'
import { UNCATEGORIZED } from '../lib/palette.js'
import { navigate } from '../lib/router.js'

const RANGES = [
  { key: 'month', label: 'This month' },
  { key: '3m', label: '3 months' },
  { key: '12m', label: '12 months' },
  { key: 'all', label: 'All time' },
]

function rangeDates(key) {
  const now = new Date()
  if (key === 'all') return {}
  if (key === 'month') return { from: isoDate(new Date(now.getFullYear(), now.getMonth(), 1)) }
  const months = key === '3m' ? 2 : 11
  return { from: isoDate(new Date(now.getFullYear(), now.getMonth() - months, 1)) }
}

export default function InsightsPage() {
  const fb = useFeedback()
  const [range, setRange] = useState('all')
  const [result, setResult] = useState({ key: null, data: null })
  const [monthTable, setMonthTable] = useState(false)
  const dates = useMemo(() => rangeDates(range), [range])

  useEffect(() => {
    let live = true
    api.summary(dates).then((d) => live && setResult({ key: range, data: d })).catch((e) => fb.error(e, 'Couldn’t load insights'))
    return () => { live = false }
  }, [dates, range, fb])
  const data = result.key === range ? result.data : null  // null while a new range loads

  const t = data?.totals
  const avg = t && t.confirmedReceipts ? Number(t.spent) / t.confirmedReceipts : 0
  const catRows = (data?.byCategory || []).map((c) => ({
    key: c.categoryId ?? 'none', label: c.category, amount: c.amount, color: c.color || UNCATEGORIZED,
    sub: plural(c.items, 'item'),
  }))
  const topMonth = data?.byMonth?.length ? data.byMonth.reduce((a, b) => (Number(b.amount) > Number(a.amount) ? b : a)) : null

  return (
    <>
      <div className="page-head">
        <div>
          <h2>Insights</h2>
          <p>Where your money goes. Only confirmed receipts count; category amounts are before tax.</p>
        </div>
        <div className="toolbar">
          <div className="segmented" role="group" aria-label="Time range">
            {RANGES.map((r) => (
              <button key={r.key} aria-pressed={range === r.key} onClick={() => setRange(r.key)}>{r.label}</button>
            ))}
          </div>
          <button className="btn" onClick={() => api.exportCsv(dates).catch((e) => fb.error(e))}><Download size={15} /> Export CSV</button>
        </div>
      </div>

      <div className="stat-grid">
        <Stat icon={Wallet} label="Total spent" value={t && money(t.spent)} sub={t && `incl. ${money(t.tax)} tax`} />
        <Stat icon={Receipt} label="Confirmed receipts" value={t?.confirmedReceipts} sub={t && plural(t.items, 'item')} />
        <Stat icon={ShoppingBag} label="Average receipt" value={t && money(avg)} sub={topMonth ? `Biggest month: ${monthLabel(topMonth.month, true)}` : ' '} />
        <Stat icon={Clock} label="Waiting for review" value={t?.pendingReview}
              sub={t && (t.pendingReview ? <a href="#/receipts" onClick={(e) => { e.preventDefault(); navigate('receipts') }}>Review now</a> : 'All caught up')} />
      </div>

      {data && !data.byCategory.length ? (
        <div className="card">
          <EmptyState icon={PieChart} title="Nothing confirmed in this range"
                      action={<button className="btn primary" onClick={() => navigate('receipts')}>Go to receipts</button>}>
            Confirm a reviewed receipt and its spending shows up here.
          </EmptyState>
        </div>
      ) : (
        <div className="insight-grid">
          <div className="card">
            <div className="card-head"><h3><BarChart3 size={16} /> Spending by category</h3></div>
            {data ? <BarList rows={catRows} /> : <ChartSkeleton />}
          </div>

          <div className="card">
            <div className="card-head"><h3><Store size={16} /> Top merchants</h3></div>
            {data ? (
              <ol className="merchants">
                {data.topMerchants.map((m, i) => (
                  <li key={m.merchant}>
                    <span className="rank">{i + 1}</span>
                    <div><div style={{ fontWeight: 600 }}>{m.merchant}</div><div className="hint">{plural(m.receipts, 'receipt')}</div></div>
                    <b className="num">{money(m.amount)}</b>
                  </li>
                ))}
              </ol>
            ) : <ChartSkeleton />}
          </div>

          <div className="card wide">
            <div className="card-head">
              <h3><CalendarRange size={16} /> Spending by month</h3>
              <div className="segmented" role="group" aria-label="View">
                <button aria-pressed={!monthTable} onClick={() => setMonthTable(false)}><BarChart3 size={13} style={{ verticalAlign: -2 }} /> Chart</button>
                <button aria-pressed={monthTable} onClick={() => setMonthTable(true)}><Table2 size={13} style={{ verticalAlign: -2 }} /> Table</button>
              </div>
            </div>
            {!data ? <ChartSkeleton /> : data.byMonth.length === 0 ? (
              <p className="muted" style={{ padding: 20 }}>No dated receipts in this range.</p>
            ) : monthTable ? (
              <table className="table-view">
                <thead><tr><th>Month</th><th>Receipts</th><th>Spent</th></tr></thead>
                <tbody>{data.byMonth.map((m) => (
                  <tr key={m.month}><td>{monthLabel(m.month, true)}</td><td>{m.receipts}</td><td>{money(m.amount)}</td></tr>
                ))}</tbody>
              </table>
            ) : <MonthColumns months={data.byMonth} />}
          </div>
        </div>
      )}
    </>
  )
}

function Stat({ icon: Icon, label, value, sub }) {
  return (
    <div className="card stat">
      <div className="label"><Icon size={15} /> {label}</div>
      {value === undefined || value === null ? <Skeleton h={30} w="60%" style={{ marginTop: 8 }} /> : <div className="value">{value}</div>}
      <div className="sub">{sub}</div>
    </div>
  )
}

function ChartSkeleton() {
  return <div style={{ padding: 20, display: 'grid', gap: 10 }}>{[90, 70, 55, 40].map((w) => <Skeleton key={w} h={14} w={`${w}%`} />)}</div>
}
