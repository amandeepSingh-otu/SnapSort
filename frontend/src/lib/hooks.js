import { useEffect, useRef } from 'react'

/** Calls fn every `ms` while `active` is true. */
export function useInterval(fn, ms, active) {
  const saved = useRef(fn)
  useEffect(() => { saved.current = fn }, [fn])
  useEffect(() => {
    if (!active) return
    const t = setInterval(() => saved.current(), ms)
    return () => clearInterval(t)
  }, [ms, active])
}

/** Single-key shortcut, ignored while typing in a field or with modifier keys. */
export function useHotkey(key, fn, enabled = true) {
  const saved = useRef(fn)
  useEffect(() => { saved.current = fn }, [fn])
  useEffect(() => {
    if (!enabled) return
    const on = (e) => {
      if (e.target.closest?.('input, textarea, select, [contenteditable]') || e.metaKey || e.ctrlKey || e.altKey) return
      if (e.key.toLowerCase() === key) {
        e.preventDefault()
        saved.current(e)
      }
    }
    window.addEventListener('keydown', on)
    return () => window.removeEventListener('keydown', on)
  }, [key, enabled])
}
