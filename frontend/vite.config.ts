import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import { apiPlugin } from './server/apiPlugin'

export default defineConfig({
  plugins: [vue(), apiPlugin()],
  server: {
    port: 5174,
  },
  preview: {
    port: 5174,
  },
})
