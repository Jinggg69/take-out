import { defineConfig, loadEnv } from 'vite'
import uni from '@dcloudio/vite-plugin-uni'
import { resolveApiOrigin } from './scripts/api-origin.mjs'

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.env.UNI_INPUT_DIR || __dirname, 'VITE_MINIAPP_')
  const publishingMiniapp = process.env.UNI_PLATFORM === 'mp-weixin' && process.env.NODE_ENV === 'production'
  const apiOrigin = resolveApiOrigin(env.VITE_MINIAPP_API_BASE_URL, publishingMiniapp)
  return {
    plugins: [uni.default ? uni.default() : uni()],
    define: { __MINIAPP_API_ORIGIN__: JSON.stringify(apiOrigin) },
    server: { port: 5178, strictPort: true },
  }
})
