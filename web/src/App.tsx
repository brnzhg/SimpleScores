import { type ReactNode, useCallback, useEffect, useRef, useState } from "react"
import { currentToken, forgetToken, loadGoogle, signIn } from "./auth"
import { Drive } from "./drive"
import { matches, pageRange, type Piece } from "./format"
import {
  addFromSamePdf, addPdf, type Library, load, purgePiece, setPinnedTags, trashUnusedPdf, updatePiece,
} from "./library"
import { countPages } from "./pdf"
import { EditDialog } from "./EditDialog"
import { messageOf, needsSignIn, run } from "./runtime"
import { SyncStatus } from "./SyncStatus"
import { TagsDialog } from "./TagField"
import { pinnedInUse, suggestedTags, tagsByUse } from "./tags"
import { Viewer } from "./Viewer"

/** Drive can only tell a server about changes, not a page, so the page asks. */
const CHECK_EVERY_MS = 15_000

export function App() {
  const [connected, setConnected] = useState(() => currentToken() !== undefined)
  const [email, setEmail] = useState<string>()
  const [library, setLibrary] = useState<Library>()
  const [busy, setBusy] = useState<string>()
  const [notice, setNotice] = useState<string>()
  const [expired, setExpired] = useState(false)
  const [open, setOpen] = useState<string>()
  const [editing, setEditing] = useState<Piece>()
  const [tagging, setTagging] = useState<Piece>()
  const [pinning, setPinning] = useState(false)
  const [checkedAt, setCheckedAt] = useState<number>()
  const [offline, setOffline] = useState(false)

  const fail = useCallback((error: unknown) => {
    if (needsSignIn(error)) setExpired(true)
    setNotice(messageOf(error))
  }, [])

  const newest = useRef(0)
  const refresh = useCallback(async () => {
    const turn = ++newest.current
    const fresh = await run(load())
    // A slow answer mustn't replace a later one.
    if (turn === newest.current) {
      setLibrary((shown) => (shown?.version === fresh.version ? shown : fresh))
      setCheckedAt(Date.now())
      setOffline(false)
    }
    return fresh
  }, [])

  /** Runs something that changes the library, then shows the result. One at a time, in order. */
  const queue = useRef(Promise.resolve())
  const act = useCallback((label: string, action: () => Promise<unknown>) => {
    queue.current = queue.current.then(async () => {
      setBusy(label)
      setNotice(undefined)
      try {
        await action()
        await refresh()
      } catch (error) {
        fail(error)
      } finally {
        setBusy(undefined)
      }
    })
    return queue.current
  }, [refresh, fail])

  useEffect(() => { loadGoogle().catch(fail) }, [fail])
  useEffect(() => {
    if (!connected) return
    void act("Loading your library…", async () => {
      setEmail(await run(Drive.use((d) => d.email())))
    })
  }, [connected, act])
  const isBusy = busy !== undefined
  // Keep up with the tablets while this tab is on screen, and catch up when coming back to it.
  useEffect(() => {
    if (!connected || isBusy) return
    let stopped = false
    let timer: ReturnType<typeof setTimeout>
    const check = async () => {
      clearTimeout(timer)
      if (document.visibilityState !== "visible") return
      try {
        await refresh()
      } catch (error) {
        if (stopped) return
        if (needsSignIn(error)) return setExpired(true)
        setOffline(true)
      }
      if (!stopped) timer = setTimeout(check, CHECK_EVERY_MS)
    }
    timer = setTimeout(check, CHECK_EVERY_MS)
    document.addEventListener("visibilitychange", check)
    return () => { stopped = true; clearTimeout(timer); document.removeEventListener("visibilitychange", check) }
  }, [connected, isBusy, refresh])

  const connect = async () => {
    try {
      await signIn()
      setNotice(undefined)
      setExpired(false)
      if (connected) await act("Refreshing…", async () => {})
      else setConnected(true)
    } catch (error) {
      setNotice(messageOf(error))
    }
  }

  const disconnect = () => {
    forgetToken()
    indexedDB.deleteDatabase("simplescores")
    location.reload()
  }

  const addFiles = (files: File[]) => act("Adding…", async () => {
    let current = library ?? await refresh()
    const problems: string[] = []
    const added: Piece[] = []
    for (const [i, file] of files.entries()) {
      setBusy(files.length > 1 ? `Adding ${i + 1} of ${files.length}: ${file.name}` : `Adding ${file.name}…`)
      try {
        const result = await run(addPdf(current, file, countPages))
        if (result.isNew) added.push(result.piece)
        else problems.push(`“${result.piece.title}” is already in your library.`)
        if (i < files.length - 1) current = await refresh()
      } catch (error) {
        if (needsSignIn(error)) throw error
        problems.push(messageOf(error))
      }
    }
    if (added.length === 1 && files.length === 1) setEditing(added[0])
    if (problems.length > 0) setNotice(problems.join(" "))
  })

  if (!connected) {
    return (
      <main className="welcome">
        <img src="./icon.svg" alt="" width={72} height={72} />
        <h1>SimpleScores</h1>
        <p className="tagline">Clean and modern sheet music management</p>
        <p>SimpleScores is an app for Android tablets. On this page you can add and organize the same library from your computer.</p>
        <button className="primary" onClick={connect}>Connect Google Drive</button>
        {notice && <p role="alert" className="notice">{notice}</p>}
        <p className="quiet">SimpleScores keeps your library in your own Google Drive, so that it's backed up and the same on every device. It can only see its own files there, and your music is never sent to anyone else.</p>
        <h2>On your tablet</h2>
        <ul>
          <li><strong>Mark up your music</strong> with simple pens and highlighters in several colors</li>
          <li><strong>Bookmark pages</strong> to jump to movements and exercises</li>
          <li><strong>Tag your library</strong> to organize and search it</li>
          <li><strong>Turn pages hands-free</strong> with a Bluetooth pedal</li>
          <li><strong>Sync and back up</strong> with Google Drive by itself</li>
        </ul>
        <p className="testing">The tablet app is in testing for now. If you've been invited, <a href="https://play.google.com/apps/testing/io.github.brnzhg.simplescores">get it on Google Play</a>, using the Google account you were invited with.</p>
        <h2>In your browser</h2>
        <ul>
          <li><strong>Manage your music</strong>: add scores, edit their details, tags and bookmarks, and view your markings</li>
        </ul>
        <footer><a href="./privacy.html">Privacy policy</a><a href="https://github.com/brnzhg/SimpleScores">Source code</a></footer>
      </main>
    )
  }

  const pinned = library?.pinned ?? []
  const usedTags = tagsByUse(library?.pieces.map((p) => p.piece).filter((p) => p.deletedAt === undefined) ?? [])
  const knownTags = suggestedTags(pinned, usedTags)
  const status = (
    <SyncStatus
      state={{ kind: expired ? "signedOut" : isBusy ? "checking" : offline ? "offline" : "ok", checkedAt }} disabled={isBusy}
      onRefresh={expired ? connect : () => act("Refreshing…", async () => {})}
    />
  )
  const opened = library?.pieces.find((p) => p.piece.id === open)?.piece
  return (
    <>
      {(notice || expired) && (
        <div role="alert" className="notice bar">
          <span>{notice ?? "Your Google session has run out."}</span>
          {expired ? <button className="primary" onClick={connect}>Reconnect</button> : <button onClick={() => setNotice(undefined)}>Dismiss</button>}
        </div>
      )}
      {library && opened
        ? <Viewer key={opened.id} library={library} piece={opened} status={status} onBack={() => setOpen(undefined)} onError={fail} />
        : (
          <LibraryView
            library={library} email={email} busy={busy} status={status} onOpen={setOpen} onEdit={setEditing} onTag={setTagging} onPin={() => setPinning(true)} onFiles={addFiles} onDisconnect={disconnect}
            onSplit={(piece) => act("Adding…", async () => setEditing(await run(addFromSamePdf(piece))))}
            onTrash={(piece) => act("Moving to trash…", () => run(updatePiece(piece.id, (p) => ({ ...p, deletedAt: Date.now() }))))}
            onRestore={(piece) => act("Restoring…", () => run(updatePiece(piece.id, ({ deletedAt: _, ...p }) => p)))}
            onPurge={(piece) => {
              if (!confirm(`Delete “${piece.title}” forever? The score and all its markings will be removed from every device.`)) return
              void act("Deleting…", async () => run(trashUnusedPdf(await run(purgePiece(piece.id)), piece.pdf.sha256)))
            }}
          />
        )}
      {editing && (
        <EditDialog
          key={editing.id} piece={editing} knownTags={knownTags} onClose={() => setEditing(undefined)}
          onSave={(change) => {
            const id = editing.id
            setEditing(undefined)
            void act("Saving…", () => run(updatePiece(id, change)))
          }}
        />
      )}
      {tagging && (
        <TagsDialog
          key={tagging.id} title={`Tags for ${tagging.title}`} initial={tagging.tags} known={knownTags}
          onDone={(tags) => {
            const { id, tags: before } = tagging
            setTagging(undefined)
            if (tags.join() !== before.join()) void act("Saving…", () => run(updatePiece(id, (p) => ({ ...p, tags }))))
          }}
        />
      )}
      {pinning && (
        <TagsDialog
          title="Pinned tags" label="Find a tag to pin" initial={pinned} known={usedTags} allowNew={false}
          onDone={(tags) => {
            setPinning(false)
            if (tags.join() !== pinned.join()) void act("Saving…", () => run(setPinnedTags(tags)))
          }}
        ><p>These come first in your library, and when you tag a piece.</p></TagsDialog>
      )}
    </>
  )
}

function LibraryView(props: {
  library: Library | undefined
  email: string | undefined
  busy: string | undefined
  status: ReactNode
  onOpen: (id: string) => void
  onEdit: (piece: Piece) => void
  onTag: (piece: Piece) => void
  onPin: () => void
  onFiles: (files: File[]) => void
  onDisconnect: () => void
  onSplit: (piece: Piece) => void
  onTrash: (piece: Piece) => void
  onRestore: (piece: Piece) => void
  onPurge: (piece: Piece) => void
}) {
  const { library, busy } = props
  const [query, setQuery] = useState("")
  const [selected, setSelected] = useState<ReadonlySet<string>>(new Set())
  const [showTrash, setShowTrash] = useState(false)
  const [dragging, setDragging] = useState(false)
  const picker = useRef<HTMLInputElement>(null)

  const byTitle = (a: Piece, b: Piece) => a.title.localeCompare(b.title, undefined, { sensitivity: "base", numeric: true })
  const all = library?.pieces.map((p) => p.piece).toSorted(byTitle) ?? []
  const active = all.filter((p) => p.deletedAt === undefined)
  const trashed = all.filter((p) => p.deletedAt !== undefined)
  const tags = [...new Set(active.flatMap((p) => p.tags))].toSorted((a, b) => a.localeCompare(b))
  const pinned = pinnedInUse(library?.pinned ?? [], tags)
  const tagChip = (tag: string) => (
    <button
      key={tag} className="tag" aria-pressed={chosen.has(tag)}
      onClick={() => setSelected(chosen.has(tag) ? new Set([...chosen].filter((t) => t !== tag)) : new Set([...chosen, tag]))}
    >{pinned.includes(tag) && <Pin />}{tag}</button>
  )
  // A tag disappears with its last piece, and mustn't stay selected.
  const chosen = new Set([...selected].filter((t) => tags.includes(t)))
  const shown = (showTrash ? trashed : active).filter((p) => matches(p, query, showTrash ? new Set() : chosen))

  const drop = (event: React.DragEvent) => {
    event.preventDefault()
    setDragging(false)
    if (!busy) props.onFiles([...event.dataTransfer.files])
  }

  return (
    <div
      className={dragging ? "library dragging" : "library"} onDrop={drop}
      onDragOver={(e) => { if (e.dataTransfer.types.includes("Files")) { e.preventDefault(); setDragging(true) } }}
      onDragLeave={(e) => { if (!e.currentTarget.contains(e.relatedTarget as Node | null)) setDragging(false) }}
    >
      <header>
        <img src="./icon.svg" alt="" width={36} height={36} />
        <input type="search" placeholder="Search titles, composers, tags and bookmarks" aria-label="Search" value={query} onChange={(e) => setQuery(e.target.value)} />
        <button className="primary" disabled={!library || !!busy} onClick={() => picker.current!.click()}>Add music</button>
        <input
          ref={picker} type="file" accept="application/pdf,.pdf" multiple hidden
          onChange={(e) => { const files = [...e.target.files!]; e.target.value = ""; if (files.length) props.onFiles(files) }}
        />
        {props.status}
        <button aria-pressed={showTrash} onClick={() => setShowTrash(!showTrash)}>Trash{trashed.length > 0 && ` (${trashed.length})`}</button>
        <button onClick={props.onDisconnect} title={props.email}>Sign out</button>
      </header>
      {!showTrash && tags.length > 0 && (
        <div className="tags">
          {pinned.map(tagChip)}
          {pinned.length > 0 && pinned.length < tags.length && <span className="divider" />}
          {tags.filter((tag) => !pinned.includes(tag)).map(tagChip)}
          <button className="tag choosePins" disabled={!!busy} onClick={props.onPin}><Pin />Choose pinned tags</button>
        </div>
      )}
      <p role="status" className="status">
        {busy ?? (library && library.unreadable > 0 ? `${library.unreadable} pieces couldn't be read. They may be damaged, or from a newer version of the app.` : "")}
      </p>
      {library && shown.length === 0 && (
        <div className="empty">
          <h2>{showTrash ? "Trash is empty" : active.length === 0 ? "Your library is empty" : "No matches"}</h2>
          {!showTrash && active.length === 0 && <p>Drop PDFs here, or use Add music. Anything on a connected tablet will show up here too.</p>}
        </div>
      )}
      <ul className="grid">
        {shown.map((piece) => (
          <li key={piece.id}>
            <Cover library={library!} piece={piece} disabled={showTrash} onOpen={() => props.onOpen(piece.id)} />
            <div className="about">
              <strong>{piece.title}</strong>
              {piece.composer && <span>{piece.composer}</span>}
              {showTrash ? <span className="quiet">{piece.tags.join(" · ")}</span> : (
                <button className="editTags" disabled={!!busy} onClick={() => props.onTag(piece)} aria-label={`Edit tags for ${piece.title}`} title="Edit tags">
                  {piece.tags.length > 0 ? piece.tags.map((tag) => <span key={tag}>{tag}</span>) : "+ Add tags"}
                </button>
              )}
            </div>
            <div className="actions">
              {showTrash ? (
                <>
                  <button disabled={!!busy} onClick={() => props.onRestore(piece)}>Restore</button>
                  <button disabled={!!busy} className="danger" onClick={() => props.onPurge(piece)}>Delete forever</button>
                </>
              ) : (
                <>
                  <button disabled={!!busy} onClick={() => props.onEdit(piece)}>Edit</button>
                  <button disabled={!!busy} onClick={() => props.onSplit(piece)} title="Add another piece from this PDF">Split</button>
                  <button disabled={!!busy} onClick={() => props.onTrash(piece)}>Delete</button>
                </>
              )}
            </div>
          </li>
        ))}
      </ul>
      {dragging && <div className="dropHint">Drop PDFs to add them</div>}
    </div>
  )
}

const Pin = () => (
  <svg className="pin" viewBox="0 0 24 24" width="13" height="13" aria-hidden="true"><path fill="currentColor" d="M16 9V4h1a1 1 0 0 0 0-2H7a1 1 0 0 0 0 2h1v5a3 3 0 0 1-3 3v2h6v7l1 1 1-1v-7h6v-2a3 3 0 0 1-3-3z" /></svg>
)

function Cover({ library, piece, disabled, onOpen }: { library: Library; piece: Piece; disabled: boolean; onOpen: () => void }) {
  const [broken, setBroken] = useState(false)
  // Drive only pictures a PDF's first page, which is someone else's for a piece from the middle of a book.
  const thumbnail = pageRange(piece).first === 0 ? library.pdfs.get(piece.pdf.sha256)?.thumbnail : undefined
  return (
    <button className="cover" disabled={disabled} onClick={onOpen} aria-label={`Open ${piece.title}`}>
      {thumbnail && !broken
        ? <img src={thumbnail} alt="" loading="lazy" referrerPolicy="no-referrer" onError={() => setBroken(true)} />
        : <span aria-hidden>♪</span>}
    </button>
  )
}
