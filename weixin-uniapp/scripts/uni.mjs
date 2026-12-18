import { spawn } from 'node:child_process'
import { fileURLToPath } from 'node:url'
import path from 'node:path'

const root = fileURLToPath(new URL('../', import.meta.url))
const args = process.argv.slice(2)
const checking = args.at(-1) === '--check'
if (checking) args.pop()
const platformIndex = args.indexOf('-p')
const platform = platformIndex >= 0 ? args[platformIndex + 1] : 'h5'
const production = args.includes('build')
const output = checking ? 'check' : production ? 'build' : 'dev'
const env = {
  ...process.env,
  UNI_INPUT_DIR: root,
  UNI_OUTPUT_DIR: path.join(root, 'unpackage/dist', output, platform),
  NODE_ENV: production ? 'production' : 'development',
}
if (checking) {
  if (!production || platform !== 'mp-weixin') throw new Error('--check requires a WeChat build')
  env.VITE_MINIAPP_API_BASE_URL = 'https://api.example.invalid'
}
const child = spawn(process.execPath, [path.join(root, 'node_modules/@dcloudio/vite-plugin-uni/bin/uni.js'), ...args], {
  cwd: root,
  env,
  stdio: 'inherit',
})
child.on('exit', code => process.exit(code ?? 1))
child.on('error', error => { console.error(error.message); process.exit(1) })
