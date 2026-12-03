import { ChartPie, Monitor, Moon, ReceiptText, ScanLine, Sun, Tags, UserRound } from 'lucide-react'
import { useCallback, useEffect, useState } from 'react'
import { api, getUser, setUser } from './api.js'
import { FeedbackProvider } from './components/feedback.jsx'
import { useRoute } from './lib/router.js'
import CategoriesPage from './pages/CategoriesPage.jsx'
import InsightsPage from './pages/InsightsPage.jsx'
import ReceiptsPage from './pages/ReceiptsPage.jsx'

const PAGES = [
  { key: 'receipts', label: 'Receipts', icon: ReceiptText },
  { key: 'categories', label: 'Categories', icon: Tags },
  { key: 'insights', label: 'Insights', icon: ChartPie },
]
const FALLBACK_USERS = [{ id: 1, displayName: 'Alex' }, { id: 2, displayName: 'Sam' }]

export default function App() {
  return (
    <FeedbackProvider>
      <Shell />
    </FeedbackProvider>
  )
}

function Shell() {
  const { page, id } = useRoute()
  const [user, setUserState] = useState(getUser)
  const [users, setUsers] = useState(FALLBACK_USERS)
  const [toReview, setToReview] = useState(0)

  useEffect(() => { api.users().then(setUsers).catch(() => {}) }, [])
  // Keep the "to review" badge fresh on every page
  useEffect(() => {
    api.listReceipts().then((rs) => setToReview(rs.filter((r) => r.status === 'NEEDS_REVIEW').length)).catch(() => {})
  }, [user, page])

  const switchUser = (uid) => {
    setUser(uid)
    setUserState(uid)
    window.location.hash = `/${page}`
  }
  const onCounts = useCallback((n) => setToReview(n), [])

  return (
    <div className="shell">
      <header className="topbar">
        <div className="brand"><span className="brand-mark"><ScanLine size={17} /></span>SnapSort</div>
        <nav className="nav" aria-label="Main">
          {PAGES.map((p) => (
            <a key={p.key} href={`#/${p.key}`} aria-current={page === p.key ? 'page' : undefined}>
              <p.icon size={16} /> {p.label}
              {p.key === 'receipts' && toReview > 0 && <span className="count" title={`${toReview} to review`}>{toReview}</span>}
            </a>
          ))}
        </nav>
        <div className="topbar-right">
          <ThemeToggle />
          <label className="cat-select" style={{ minWidth: 130 }} title="Demo user (no login yet)">
            <UserRound size={14} style={{ position: 'absolute', left: 10, color: 'var(--text-3)' }} />
            <select className="select" style={{ paddingLeft: 30 }} value={user} aria-label="Demo user"
                    onChange={(e) => switchUser(Number(e.target.value))}>
              {users.map((u) => <option key={u.id} value={u.id}>{u.displayName}</option>)}
            </select>
          </label>
        </div>
      </header>
      <main className="content" key={user}>
        {page === 'categories' && <CategoriesPage />}
        {page === 'insights' && <InsightsPage />}
        {page !== 'categories' && page !== 'insights' && <ReceiptsPage selectedId={id} onCountsChange={onCounts} />}
      </main>
    </div>
  )
}

const THEMES = [
  { key: 'system', icon: Monitor, label: 'System theme' },
  { key: 'light', icon: Sun, label: 'Light theme' },
  { key: 'dark', icon: Moon, label: 'Dark theme' },
]

function ThemeToggle() {
  const [theme, setTheme] = useState(() => {
    try { return localStorage.getItem('snapsort.theme') || 'system' } catch { return 'system' }
  })
  useEffect(() => {
    const root = document.documentElement
    if (theme === 'system') root.removeAttribute('data-theme')
    else root.setAttribute('data-theme', theme)
    try { localStorage.setItem('snapsort.theme', theme) } catch { /* private mode */ }
  }, [theme])
  const i = THEMES.findIndex((t) => t.key === theme)
  const next = THEMES[(i + 1) % THEMES.length]
  const Icon = THEMES[i].icon
  return (
    <button className="btn ghost icon" onClick={() => setTheme(next.key)} title={`${THEMES[i].label} (switch to ${next.label.toLowerCase()})`}
            aria-label={`${THEMES[i].label}. Switch to ${next.label.toLowerCase()}`}>
      <Icon size={17} />
    </button>
  )
}
