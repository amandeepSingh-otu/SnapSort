import { GraduationCap, Plus, Sparkles, Tags, Trash2, X } from 'lucide-react'
import { useCallback, useEffect, useRef, useState } from 'react'
import { api } from '../api.js'
import { useFeedback } from '../lib/feedbackContext.js'
import { EditableText, EmptyState, Skeleton } from '../components/ui.jsx'
import { plural } from '../lib/format.js'
import { colorOf, nextColor, PALETTE, STARTER_CATEGORIES } from '../lib/palette.js'

export default function CategoriesPage() {
  const fb = useFeedback()
  const [data, setData] = useState(null)
  const [seeding, setSeeding] = useState(false)

  const load = useCallback(() => api.listCategories().then(setData).catch((e) => {
    fb.error(e, 'Couldn’t load categories')
    setData((d) => d ?? { categories: [], examples: [] })
  }), [fb])
  useEffect(() => { load() }, [load])

  const seed = async () => {
    setSeeding(true)
    const used = [...(data?.categories || [])]
    try {
      for (const s of STARTER_CATEGORIES) {
        if (used.some((c) => c.name.toLowerCase() === s.name.toLowerCase())) continue
        const color = nextColor(used)
        await api.createCategory(s.name, s.examples, color)
        used.push({ name: s.name, color })
      }
      fb.success('Starter categories added', 'Rename them or add your own examples any time.')
    } catch (e) {
      fb.error(e)
    } finally {
      setSeeding(false)
      load()
    }
  }

  const cats = data?.categories || []
  const corrections = (data?.examples || []).filter((x) => x.source === 'CORRECTION').length

  return (
    <>
      <div className="page-head">
        <div>
          <h2>Categories</h2>
          <p>Each category is a name and a few examples. Nothing is trained: every correction you make on a receipt becomes a new example right away.</p>
        </div>
        <div className="legend-inline" aria-label="Example types">
          <span><i style={{ background: 'var(--surface-sunken)', border: '1px solid var(--border-strong)' }} /> Typed by you</span>
          <span><i style={{ background: 'var(--good-soft)', border: '1px solid var(--good)' }} /> Learned from a correction {corrections > 0 && `(${corrections})`}</span>
        </div>
      </div>

      <NewCategory categories={cats} onCreated={load} />

      {data === null ? (
        <div className="cat-grid">{[0, 1, 2].map((i) => <Skeleton key={i} h={180} style={{ borderRadius: 16 }} />)}</div>
      ) : cats.length === 0 ? (
        <div className="card">
          <EmptyState icon={Tags} title="No categories yet"
                      action={<button className="btn primary" onClick={seed} disabled={seeding}><Sparkles size={15} /> {seeding ? 'Adding…' : 'Add 5 starter categories'}</button>}>
            Create your own above, or start with Groceries, Snacks, Drinks, Household and Personal care.
          </EmptyState>
        </div>
      ) : (
        <div className="cat-grid">
          {cats.map((c, i) => (
            <CategoryCard key={c.id} category={c} index={i} allCategories={cats}
                          examples={data.examples.filter((x) => x.categoryId === c.id)} onChange={load} />
          ))}
        </div>
      )}
    </>
  )
}

function NewCategory({ categories, onCreated }) {
  const fb = useFeedback()
  const [name, setName] = useState('')
  const [examples, setExamples] = useState('')
  const [color, setColor] = useState(null)
  const [saving, setSaving] = useState(false)
  const [picking, setPicking] = useState(false)
  const shown = color || nextColor(categories)

  const submit = async (e) => {
    e.preventDefault()
    if (!name.trim()) return
    setSaving(true)
    try {
      const list = examples.split(',').map((s) => s.trim()).filter(Boolean)
      await api.createCategory(name.trim(), list, shown)
      fb.success(`Added ${name.trim()}`, list.length ? `With ${plural(list.length, 'example')}.` : 'Add a few examples so it matches well.')
      setName('')
      setExamples('')
      setColor(null)
      onCreated()
    } catch (err) {
      fb.error(err, 'Couldn’t add the category')
    } finally {
      setSaving(false)
    }
  }

  return (
    <div className="card new-cat">
      <form onSubmit={submit}>
        <div className="field">
          <span>Color</span>
          <button type="button" className="swatch-btn" style={{ '--cat': shown, width: 34, height: 34 }}
                  aria-label="Choose a color" onClick={() => setPicking((p) => !p)} />
        </div>
        <label className="field">
          <span>Name</span>
          <input className="input" placeholder="e.g. Snacks" value={name} onChange={(e) => setName(e.target.value)} maxLength={60} required />
        </label>
        <label className="field examples-field">
          <span>Examples, separated by commas</span>
          <input className="input" placeholder="chips, chocolate, cookies" value={examples} onChange={(e) => setExamples(e.target.value)} />
        </label>
        <button className="btn primary" disabled={saving || !name.trim()} style={{ height: 34 }}>
          <Plus size={15} /> {saving ? 'Adding…' : 'Add category'}
        </button>
      </form>
      {picking && <Swatches value={shown} onPick={(hex) => { setColor(hex); setPicking(false) }} />}
    </div>
  )
}

function Swatches({ value, onPick }) {
  return (
    <div className="swatches" style={{ marginTop: 10 }} role="group" aria-label="Colors">
      {PALETTE.map((p) => (
        <button key={p.hex} type="button" style={{ background: p.hex }} aria-pressed={value?.toLowerCase() === p.hex}
                title={p.name} aria-label={p.name} onClick={() => onPick(p.hex)} />
      ))}
    </div>
  )
}

function CategoryCard({ category: c, examples, index, onChange }) {
  const fb = useFeedback()
  const [phrase, setPhrase] = useState('')
  const [picking, setPicking] = useState(false)
  const [adding, setAdding] = useState(false)
  const input = useRef(null)

  const addExample = async (e) => {
    e.preventDefault()
    const text = phrase.trim()
    if (!text) return
    setAdding(true)
    try {
      await api.addExample(c.id, text)
      setPhrase('')
      onChange()
      input.current?.focus()
    } catch (err) {
      fb.error(err)
    } finally {
      setAdding(false)
    }
  }

  const removeExample = async (x) => {
    try {
      await api.deleteExample(x.id)
      onChange()
    } catch (err) { fb.error(err) }
  }

  const remove = async () => {
    const ok = await fb.confirm({
      title: `Delete “${c.name}”?`, danger: true, confirmLabel: 'Delete category',
      message: `Its ${plural(examples.length, 'example')} go too. Items already in this category become uncategorized.`,
    })
    if (!ok) return
    try {
      await api.deleteCategory(c.id)
      fb.success(`Deleted ${c.name}`)
      onChange()
    } catch (err) { fb.error(err) }
  }

  const update = async (fields) => {
    try {
      await api.updateCategory(c.id, fields)
      onChange()
    } catch (err) {
      fb.error(err)
      throw err
    }
  }

  const learned = examples.filter((x) => x.source === 'CORRECTION').length

  return (
    <div className="card cat-card" style={{ '--cat': colorOf(c), animationDelay: `${Math.min(index, 12) * 30}ms` }}>
      <div className="cat-card-head">
        <button className="swatch-btn" aria-label={`Change color of ${c.name}`} onClick={() => setPicking((p) => !p)} />
        <h3><EditableText value={c.name} label="category name" onSave={(name) => update({ name })} /></h3>
        <button className="btn ghost icon sm" onClick={remove} aria-label={`Delete ${c.name}`} title="Delete category"><Trash2 size={14} /></button>
      </div>
      {picking && <Swatches value={c.color} onPick={(color) => { setPicking(false); update({ color }).catch(() => {}) }} />}

      <div className="cat-stats">
        <span><b>{examples.length}</b> {examples.length === 1 ? 'example' : 'examples'}</span>
        {learned > 0 && <span><GraduationCap size={12} style={{ verticalAlign: -1 }} /> <b>{learned}</b> learned</span>}
      </div>

      <div className="chips">
        {examples.length === 0 && <span className="chip empty">No examples yet: matching uses the name only</span>}
        {examples.map((x) => (
          <span key={x.id} className={`chip ${x.source}`} title={x.source === 'CORRECTION' ? 'Learned from a correction' : 'Typed by you'}>
            {x.phrase}
            <button onClick={() => removeExample(x)} aria-label={`Remove ${x.phrase}`}><X size={11} /></button>
          </span>
        ))}
      </div>

      <form className="add-example" onSubmit={addExample}>
        <input ref={input} className="input" placeholder="Add an example…" value={phrase} maxLength={120}
               onChange={(e) => setPhrase(e.target.value)} aria-label={`New example for ${c.name}`} />
        <button className="btn sm" disabled={adding || !phrase.trim()} style={{ height: 30 }}><Plus size={14} /> Add</button>
      </form>
    </div>
  )
}
