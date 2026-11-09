import path from 'node:path'
import tailwindcss from '@tailwindcss/vite'
import react from '@vitejs/plugin-react'
import { type Plugin } from 'vite'
import { defineConfig } from 'vitest/config'

/**
 * 只在建置輸出加 CSP（開發伺服器會注入行內腳本，加了會擋掉熱更新）。
 * 允許 Cloudflare Web Analytics：Cloudflare 代理時自動插入 static.cloudflareinsights.com 的 beacon，
 * beacon 回報到 cloudflareinsights.com（或同網域 /cdn-cgi/rum）。
 */
const CSP =
  "default-src 'self'; script-src 'self' https://static.cloudflareinsights.com; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; " +
  "font-src 'self'; connect-src 'self' https://cloudflareinsights.com; object-src 'none'; base-uri 'self'"
function cspOnBuild(): Plugin {
  return {
    name: 'docrefinery-csp',
    apply: 'build',
    transformIndexHtml: (html) =>
      html.replace('<head>', `<head>
    <meta http-equiv="Content-Security-Policy" content="${CSP}" />`),
  }
}

/**
 * 文煉前端：建置輸出到 api 的靜態目錄 /app/，由 Spring Boot 提供；
 * 開發時 Vite dev server 把 /api 代理到本機應用（8090），SSE 可直接通過。
 */
export default defineConfig({
  base: '/app/',
  plugins: [react(), tailwindcss(), cspOnBuild()],
  resolve: {
    alias: { '@': path.resolve(__dirname, './src') },
  },
  build: {
    outDir: '../api/src/main/resources/static/app',
    emptyOutDir: true,
  },
  server: {
    // 代理目標預設本機 api；設 API_TARGET（例如線上網址）可直接看線上資料
    proxy: Object.fromEntries(
      ['/api', '/projects', '/viewer'].map((k) => [k, { target: process.env.API_TARGET ?? 'http://localhost:8090', changeOrigin: true }]),
    ),
  },
  test: {
    environment: 'jsdom',
    setupFiles: ['./src/test/setup.ts'],
  },
})
