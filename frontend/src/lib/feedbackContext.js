import { createContext, useContext } from 'react'

export const FeedbackContext = createContext(null)

/** Toasts and confirm dialogs: fb.success(title, text), fb.error(err), await fb.confirm({...}). */
export const useFeedback = () => useContext(FeedbackContext)
