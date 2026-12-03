import { useEffect, useState } from 'react'

// Tiny hash router: #/receipts/12, #/categories, #/insights. A refresh keeps you where you were.
const parse = () => {
  const [page, id] = window.location.hash.replace(/^#\/?/, '').split('/')
  return { page: page || 'receipts', id: id ? Number(id) : null }
}

export function useRoute() {
  const [route, setRoute] = useState(parse)
  useEffect(() => {
    const on = () => setRoute(parse())
    window.addEventListener('hashchange', on)
    return () => window.removeEventListener('hashchange', on)
  }, [])
  return route
}

export const navigate = (page, id) => {
  window.location.hash = id ? `/${page}/${id}` : `/${page}`
}
