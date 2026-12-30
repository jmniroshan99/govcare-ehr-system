import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'
import tailwindcss from '@tailwindcss/vite'

export default defineConfig({
  plugins: [react(), tailwindcss()],
  // The Python environments and installer contain unrelated HTML entry points.
  optimizeDeps: { entries: ['index.html'] },
  server: {
    host: "127.0.0.1",
    port: 5300,
    strictPort: true,
    watch: {
      ignored: [
        '**/{build,release,verification,logs,output,ml-training,ML_Server,spring-api,ai-cdss-service}/**',
        '**/.venv*/**',
      ],
    },
    warmup: { clientFiles: ['./src/main.tsx', './src/pages/Login.tsx'] },
  },
  preview: {
    host: "127.0.0.1",
    port: 4173,
    strictPort: true,
  },
  build: {
    // Keep chart and PDF dependencies in the lazy pages that actually use them.
    chunkSizeWarningLimit: 900,
  },
})
