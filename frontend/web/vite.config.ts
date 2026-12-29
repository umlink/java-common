import { defineConfig, loadEnv } from 'vite'
import react from '@vitejs/plugin-react'
import tailwindcss from '@tailwindcss/vite'

export default defineConfig(({ mode }) => {
  const prefix = loadEnv(mode, process.cwd(), 'VITE_').VITE_API_PREFIX || '/api'
  const proxy = { [prefix]: process.env.BACKEND_URL || 'http://127.0.0.1:8080' }
  return {
    plugins: [react(), tailwindcss()],
    server: { proxy },
    preview: { proxy },
  }
})
