import { useEffect, useState } from "react"

export type SyncState = { kind: "ok" | "checking" | "offline" | "signedOut"; checkedAt: number | undefined }

/** When this page last matched what's in Drive. */
export function SyncStatus({ state, onRefresh, disabled }: { state: SyncState; onRefresh: () => void; disabled: boolean }) {
  const [now, setNow] = useState(Date.now())
  useEffect(() => {
    setNow(Date.now())
    const timer = setInterval(() => setNow(Date.now()), 5_000)
    return () => clearInterval(timer)
  }, [state.checkedAt])

  const synced = state.checkedAt === undefined ? "Not synced yet" : `Synced ${ago(now - state.checkedAt)}`
  const label = { ok: synced, checking: "Syncing…", offline: "Can't reach Drive", signedOut: "Sync paused" }[state.kind]
  const title = state.kind === "ok" || state.checkedAt === undefined
    ? "Changes in your Google Drive show up here within seconds. A tablet sends its changes there a few seconds after you make them, if it's online."
    : `${synced}. ${state.kind === "signedOut" ? "Reconnect to carry on." : "Trying again shortly."}`
  return (
    <button className={`sync ${state.kind}`} title={title} aria-label={`${label}. Sync now`} disabled={disabled} onClick={onRefresh}>
      <svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true"><path fill="currentColor" d="M12 4a8 8 0 0 1 6.9 4H16v2h6V4h-2v2.3A10 10 0 0 0 2 12h2a8 8 0 0 1 8-8m8 8a8 8 0 0 1-14.9 4H8v-2H2v6h2v-2.3A10 10 0 0 0 22 12z" /></svg>
      <span>{label}</span>
    </button>
  )
}

export function ago(ms: number): string {
  const minutes = Math.floor(ms / 60_000)
  if (minutes < 1) return "just now"
  if (minutes < 60) return `${minutes} min ago`
  const hours = Math.floor(minutes / 60)
  return hours < 24 ? `${hours} hr ago` : `${Math.floor(hours / 24)} d ago`
}
