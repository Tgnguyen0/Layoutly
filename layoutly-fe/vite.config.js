import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: {
      // https://layoutly-be.onrender.com
      // Trong dev, forward /api sang backend Spring Boot (layoutly-be) chay o port 8080
      '/api': {
        target: 'https://layoutly-be.onrender.com',
        changeOrigin: true,
        timeout: 300000,
        proxyTimeout: 300000,
      },
    },
  },
})
