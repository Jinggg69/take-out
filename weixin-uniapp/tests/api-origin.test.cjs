const { test } = require('node:test')
const assert = require('node:assert/strict')

test('local defaults and device origins work during development', async () => {
  const { resolveApiOrigin } = await import('../scripts/api-origin.mjs')
  assert.equal(resolveApiOrigin(undefined, false), 'http://localhost:8080')
  assert.equal(resolveApiOrigin('http://192.168.1.10:8080/', false), 'http://192.168.1.10:8080')
})

test('a release requires an explicit HTTPS domain', async () => {
  const { resolveApiOrigin } = await import('../scripts/api-origin.mjs')
  assert.equal(resolveApiOrigin('https://api.example.invalid/', true), 'https://api.example.invalid')
  for (const value of [
    undefined, '', 'not a URL', 'http://api.example.invalid', 'https://localhost',
    'https://api.localhost', 'https://127.0.0.1', 'https://[::1]', 'https://api.example.invalid/user',
    'https://name:password@api.example.invalid', 'https://api.example.invalid/?token=1',
    'https://api.example.invalid/#fragment'
  ]) {
    assert.throws(() => resolveApiOrigin(value, true), /VITE_MINIAPP_API_BASE_URL/)
  }
})
