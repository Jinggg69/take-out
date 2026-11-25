import { isIP } from 'node:net'

export function resolveApiOrigin(value, publishingMiniapp) {
  const setting = 'VITE_MINIAPP_API_BASE_URL'
  const configured = value?.trim()
  if (!configured) {
    if (publishingMiniapp) throw new Error(`Set ${setting} to the HTTPS API origin before building the Mini Program.`)
    return 'http://localhost:8080'
  }
  if (!/^https?:\/\//i.test(configured) || !URL.canParse(configured)) {
    throw new Error(`${setting} must be an HTTP or HTTPS origin.`)
  }
  const url = new URL(configured)
  if (url.username || url.password || url.href !== url.origin + '/') {
    throw new Error(`${setting} must contain only the origin, without a path, credentials, query or fragment.`)
  }
  const host = url.hostname.replace(/\.$/, '')
  if (publishingMiniapp && (url.protocol !== 'https:' || !host.includes('.') || host.endsWith('.localhost') || isIP(host))) {
    throw new Error(`${setting} must use HTTPS and a domain name registered with the Mini Program.`)
  }
  return url.origin
}
