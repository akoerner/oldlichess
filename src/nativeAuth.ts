import { Capacitor, registerPlugin } from '@capacitor/core'
import globalConfig from './config'
import { ErrorResponse } from './http'
import { hasNetwork } from './utils'

interface LichessAuthPlugin {
  signIn(options: {
    username: string
    password: string
    token: string | null
    origin: string
  }): Promise<{ sessionId: string }>
}

const LichessAuth = registerPlugin<LichessAuthPlugin>('LichessAuth')

/**
 * Whether a failed sign in is worth retrying through a WebView.
 *
 * Cloudflare answers the app's POST to /login with a managed challenge, and
 * that response carries no Access-Control-Allow-Origin, so the WebView drops it
 * and fetch rejects with status 0 before any code sees it. A dead connection
 * rejects the same way, hence the network check. A 403 covers the case where
 * the challenge does come through with its headers intact.
 */
export function shouldRetryInWebView(err: ErrorResponse): boolean {
  if (Capacitor.getPlatform() !== 'android') return false
  if (!hasNetwork()) return false
  return err.status === 0 || err.status === 403
}

/**
 * Signs in by submitting the credentials as a real form navigation inside a
 * WebView, which lets Cloudflare render and clear its challenge, and returns
 * the session id read out of the resulting cookie.
 */
export function webViewSignIn(
  username: string,
  password: string,
  token: string | null
): Promise<string> {
  return LichessAuth.signIn({
    username,
    password,
    token,
    origin: globalConfig.apiEndPoint,
  })
  .then(res => res.sessionId)
  .catch((err: unknown) => {
    throw { status: 0, body: (err as Error)?.message ?? 'Sign in failed' }
  })
}
