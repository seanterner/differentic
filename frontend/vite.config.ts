import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

// The backend runs on port 8080. Proxying keeps API calls same-origin so the
// session cookie that scopes file IDs works in development without CORS.
const backend = 'http://localhost:8080'

export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: {
      '/upload': backend,
      '/compare': backend,
      '/comparisons': backend,
      '/v3/api-docs': backend,
      '/swagger-ui': backend,
    },
  },
})
