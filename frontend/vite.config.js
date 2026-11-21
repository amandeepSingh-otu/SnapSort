import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

// In development, /api calls go to Spring Boot on port 8080.
export default defineConfig({
  plugins: [react()],
  server: {
    proxy: {
      '/api': 'http://localhost:8080',
    },
  },
})
