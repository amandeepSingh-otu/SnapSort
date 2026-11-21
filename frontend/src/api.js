// Thin client for the Spring Boot API. Every call sends X-User-Id (demo users) until real login exists.
const read = () => {
  try { return Number(localStorage.getItem('snapsort.user')) || 1 } catch { return 1 }
}
let userId = read()
export const getUser = () => userId
export const setUser = (id) => {
  userId = id
  try { localStorage.setItem('snapsort.user', String(id)) } catch { /* private mode */ }
}

export class ApiError extends Error {
  constructor(status, message, fields) {
    super(message)
    this.status = status
    this.fields = fields
  }
}

async function request(path, options = {}) {
  let res
  try {
    res = await fetch(`/api${path}`, {
      ...options,
      headers: { 'X-User-Id': String(userId), ...(options.headers || {}) },
    })
  } catch {
    throw new ApiError(0, 'Can’t reach the server. Is the backend running?')
  }
  if (!res.ok) {
    // The backend answers with RFC 9457 problem details: {title, detail, errors?}
    let message = res.statusText || `Request failed (${res.status})`
    let fields
    try {
      const body = await res.json()
      message = body.detail || body.title || message
      fields = body.errors
      if (fields) message += ': ' + Object.entries(fields).map(([k, v]) => `${k} ${v}`).join(', ')
    } catch { /* not JSON */ }
    throw new ApiError(res.status, message, fields)
  }
  if (res.status === 204) return null
  const type = res.headers.get('content-type') || ''
  return type.includes('json') ? res.json() : res
}

const json = (method, body) => ({ method, headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) })
const query = (params) => {
  const q = new URLSearchParams(Object.entries(params).filter(([, v]) => v))
  return q.toString() ? `?${q}` : ''
}

export const api = {
  users: () => request('/users'),

  listReceipts: () => request('/receipts'),
  getReceipt: (id) => request(`/receipts/${id}`),
  uploadReceipt: (file) => {
    const form = new FormData()
    form.append('file', file)
    return request('/receipts', { method: 'POST', body: form })
  },
  imageUrl: async (id) => URL.createObjectURL(await (await request(`/receipts/${id}/image`)).blob()),
  editReceipt: (id, fields) => request(`/receipts/${id}`, json('PATCH', fields)),
  confirmReceipt: (id) => request(`/receipts/${id}/confirm`, { method: 'POST' }),
  retryReceipt: (id) => request(`/receipts/${id}/retry`, { method: 'POST' }),
  deleteReceipt: (id) => request(`/receipts/${id}`, { method: 'DELETE' }),
  editItem: (itemId, fields) => request(`/items/${itemId}`, json('PATCH', fields)),

  listCategories: () => request('/categories'),
  createCategory: (name, examples, color) => request('/categories', json('POST', { name, examples, color })),
  updateCategory: (id, fields) => request(`/categories/${id}`, json('PATCH', fields)),
  deleteCategory: (id) => request(`/categories/${id}`, { method: 'DELETE' }),
  addExample: (categoryId, phrase) => request(`/categories/${categoryId}/examples`, json('POST', { phrase })),
  deleteExample: (id) => request(`/examples/${id}`, { method: 'DELETE' }),

  summary: (range = {}) => request(`/summary${query(range)}`),
  exportCsv: async (range = {}) => {
    const blob = await (await request(`/export.csv${query(range)}`)).blob()
    const a = document.createElement('a')
    a.href = URL.createObjectURL(blob)
    a.download = 'snapsort-expenses.csv'
    a.click()
    setTimeout(() => URL.revokeObjectURL(a.href), 1000)
  },
}
