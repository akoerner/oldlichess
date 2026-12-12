import { Capacitor, registerPlugin } from '@capacitor/core'
import globalConfig from './config'
import { ErrorResponse, fetchJSON } from './http'
import { hasNetwork } from './utils'

interface NativeResponse {
  status: number
  body: string
  cf: string
  turnstile: 'off' | 'ok' | 'failed' | ''
}

interface LichessAuthPlugin {
  post(options: {
    path: string
    page: string
    body: string
    origin: string
    apiVersion: number
  }): Promise<NativeResponse>
}

const LichessAuth = registerPlugin<LichessAuthPlugin>('LichessAuth')

function describeFailure(res: NativeResponse): unknown {
  if (res.cf !== '') return `Blocked by Cloudflare (${res.cf}).`
  try {
    return JSON.parse(res.body)
  } catch (_) {
    // a rejected Turnstile is answered with the login page itself rather than
    // a form error, so an html body here is not a parse failure
    return `HTTP ${res.status}, turnstile ${res.turnstile || 'unknown'}.`
  }
}

function nativePost<T>(path: string, body: string): Promise<T> {
  return LichessAuth.post({
    path,
    // switch keeps serveLogin on the form instead of redirecting to the lobby
    // when the WebView still holds a session from an earlier sign in
    page: path === '/login' ? '/login?switch=1' : path,
    body,
    origin: globalConfig.apiEndPoint,
    apiVersion: globalConfig.apiVersion,
  })
  .then(res => {
    if (res.status >= 200 && res.status < 300) return JSON.parse(res.body) as T
    throw { status: res.status, body: describeFailure(res) }
  })
  .catch((err: unknown) => {
    const e = err as Partial<ErrorResponse> | null | undefined
    if (typeof e?.status === 'number') throw e
    throw { status: 0, body: (err as Error)?.message ?? 'Sign in failed' }
  })
}

/**
 * POST to an endpoint that Cloudflare only accepts from a lichess served page.
 *
 * The direct request is tried first, so nothing changes for as long as it
 * works. A challenge response carries no Access-Control-Allow-Origin, so the
 * WebView drops it and fetch rejects with status 0, which is the same shape a
 * dead connection produces; the network check tells those two apart before
 * paying for a second WebView.
 */
export function postAuthJSON<T>(path: string, body: string): Promise<T> {
  return fetchJSON<T>(path, { method: 'POST', body }, true)
  .catch((err: ErrorResponse) => {
    if (err.status === 0 && hasNetwork() && Capacitor.getPlatform() === 'android') {
      return nativePost<T>(path, body)
    }
    throw err
  })
}
