/*
 * Google sign-in for a page with no server. Google hands the page a token that lasts about an hour;
 * after that it takes a click to get another, usually without any further questions.
 */

const CLIENT_ID = "572277903846-oidrra6k54qd462pttgp8nu10recrqce.apps.googleusercontent.com"
/** Only files SimpleScores made or was given, not the rest of the person's Drive. */
const SCOPE = "https://www.googleapis.com/auth/drive.file"
const KEY = "token"

interface TokenResponse { access_token?: string; expires_in?: number | string; error?: string; error_description?: string }
interface Google {
  accounts: {
    oauth2: {
      initTokenClient(options: {
        client_id: string
        scope: string
        callback: (response: TokenResponse) => void
        error_callback: (error: { type: string; message?: string }) => void
      }): { requestAccessToken(options?: { prompt?: string }): void }
      hasGrantedAllScopes(response: TokenResponse, scope: string): boolean
      revoke(token: string, done: () => void): void
    }
  }
}
declare global {
  interface Window { google?: Google }
}

let script: Promise<Google> | undefined

/** Call early: browsers only allow the sign-in window to open straight after a click. */
export function loadGoogle(): Promise<Google> {
  script ??= new Promise<Google>((resolve, reject) => {
    const element = document.createElement("script")
    element.src = "https://accounts.google.com/gsi/client"
    element.onload = () => resolve(window.google!)
    element.onerror = () => {
      script = undefined
      reject(new Error("Couldn't reach Google sign-in. Check your connection, or whether something is blocking it."))
    }
    document.head.append(element)
  })
  return script
}

/** The current token, if there is one with a little life left. It is forgotten when the tab closes. */
export function currentToken(): string | undefined {
  const saved = sessionStorage.getItem(KEY)
  if (!saved) return undefined
  const { token, expires } = JSON.parse(saved) as { token: string; expires: number }
  return expires > Date.now() + 30_000 ? token : undefined
}

export const forgetToken = () => sessionStorage.removeItem(KEY)

export async function signIn(): Promise<void> {
  const google = await loadGoogle()
  await new Promise<void>((resolve, reject) => {
    google.accounts.oauth2.initTokenClient({
      client_id: CLIENT_ID,
      scope: SCOPE,
      callback: (response) => {
        if (!response.access_token) return reject(new Error(response.error_description ?? response.error ?? "Google sign-in failed."))
        if (!google.accounts.oauth2.hasGrantedAllScopes(response, SCOPE)) {
          return reject(new Error("SimpleScores needs the Google Drive box ticked to store your library there."))
        }
        const expires = Date.now() + Number(response.expires_in ?? 3600) * 1000
        sessionStorage.setItem(KEY, JSON.stringify({ token: response.access_token, expires }))
        resolve()
      },
      error_callback: (error) => reject(new Error(
        error.type === "popup_closed" ? "The sign-in window was closed." :
        error.type === "popup_failed_to_open" ? "The browser blocked the sign-in window. Allow pop-ups for this page." :
        error.message ?? "Google sign-in failed.",
      )),
    }).requestAccessToken({ prompt: "" })
  })
}
