import { Capacitor, registerPlugin } from '@capacitor/core'
import globalConfig from './config'

interface LichessAuthPlugin {
  signIn(options: { origin: string }): Promise<{ sessionId: string }>
}

const LichessAuth = registerPlugin<LichessAuthPlugin>('LichessAuth')

export function canSignInWithWebView(): boolean {
  return Capacitor.getPlatform() === 'android'
}

/**
 * Signs in on lichess's own login page in a WebView and returns the session id
 * read out of the resulting cookie.
 *
 * Posting the credentials from the app is answered by a Cloudflare managed
 * challenge that only clears by being rendered, and clearing it drops the post
 * body. lichess's page handles that, and Turnstile, on its own.
 */
export function webViewSignIn(): Promise<string> {
  return LichessAuth.signIn({ origin: globalConfig.apiEndPoint })
  .then(res => res.sessionId)
  .catch((err: unknown) => {
    throw { status: 0, body: (err as Error)?.message ?? 'Sign in failed' }
  })
}
