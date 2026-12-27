import type { PDFDocumentProxy } from "pdfjs-dist"
import { type ReactNode, useEffect, useRef, useState } from "react"
import { inOrder, type MarkingSet, pageRange, type Piece, type Stroke } from "./format"
import { drawStrokes } from "./ink"
import { type Library, readMarkings, readPdf } from "./library"
import { openPdf } from "./pdf"
import { run } from "./runtime"

/** Shows a score with its markings. Drawing is left to the tablet. */
export function Viewer({ library, piece, status, onBack, onError }: {
  library: Library
  piece: Piece
  status: ReactNode
  onBack: () => void
  onError: (error: unknown) => void
}) {
  const [document, setDocument] = useState<PDFDocumentProxy>()
  const [sets, setSets] = useState<MarkingSet[]>([])
  const [setId, setSetId] = useState<string>()
  const pages = useRef(new Map<number, HTMLElement>())
  const { first, last } = pageRange(piece)

  useEffect(() => {
    let closed = false
    let close = () => {}
    run(readPdf(library, piece)).then(async (data) => {
      if (closed) return
      const task = openPdf(data)
      close = () => void task.destroy()
      const opened = await task.promise
      if (!closed) setDocument(opened)
    }).catch((error) => { if (!closed) onError(error) })
    return () => { closed = true; close() }
    // The PDF never changes, so refreshing the library needn't reload it.
  }, [piece.pdf.sha256])

  useEffect(() => {
    let closed = false
    run(readMarkings(library, piece.id)).then((found) => {
      if (closed) return
      setSets(found)
      setSetId((current) => (current === "" || found.some((s) => s.id === current) ? current : found[0]?.id))
    }).catch((error) => { if (!closed) onError(error) })
    return () => { closed = true }
  }, [library, piece.id])

  const shown = sets.find((s) => s.id === setId)
  const bookmarks = inOrder(piece.bookmarks).filter((b) => b.page >= first && b.page <= last)

  return (
    <div className="viewer">
      <header>
        <button onClick={onBack}>← Library</button>
        <h1>{piece.title}{piece.composer && <span className="quiet"> {piece.composer}</span>}</h1>
        {sets.length > 0 && (
          <label>Markings <select value={setId} onChange={(e) => setSetId(e.target.value)}>
            {sets.map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}
            <option value="">None</option>
          </select></label>
        )}
        {status}
      </header>
      <div className="body">
        {bookmarks.length > 0 && (
          <nav aria-label="Bookmarks">
            {bookmarks.map((b) => (
              <button key={b.id} className={b.sub ? "sub" : ""} onClick={() => pages.current.get(b.page)?.scrollIntoView()}>
                <span>{b.title}</span><span className="quiet">{b.page - first + 1}</span>
              </button>
            ))}
          </nav>
        )}
        <main>
          {!document && <p role="status">Opening…</p>}
          {document && Array.from({ length: last - first + 1 }, (_, i) => first + i).map((page) => (
            <Page
              key={page} document={document} page={page} label={`Page ${page - first + 1}`} strokes={shown?.pages[page] ?? none}
              register={(element) => { if (element) pages.current.set(page, element); else pages.current.delete(page) }}
            />
          ))}
        </main>
      </div>
    </div>
  )
}

const none: ReadonlyArray<Stroke> = []

function Page({ document, page, label, strokes, register }: {
  document: PDFDocumentProxy
  page: number
  label: string
  strokes: ReadonlyArray<Stroke>
  register: (element: HTMLElement | null) => void
}) {
  const box = useRef<HTMLDivElement>(null)
  const score = useRef<HTMLCanvasElement>(null)
  const ink = useRef<HTMLCanvasElement>(null)
  const [near, setNear] = useState(false)
  const [width, setWidth] = useState(0)
  const [ratio, setRatio] = useState(1.414)

  // Only pages close to the screen are drawn, since a book can have hundreds.
  useEffect(() => {
    const nearby = new IntersectionObserver(([entry]) => setNear(entry!.isIntersecting), { rootMargin: "100% 0px" })
    const resize = new ResizeObserver(([entry]) => setWidth(Math.round(entry!.contentRect.width * devicePixelRatio)))
    nearby.observe(box.current!)
    resize.observe(box.current!)
    return () => { nearby.disconnect(); resize.disconnect() }
  }, [])

  useEffect(() => {
    if (!near || width === 0) return
    let cancelled = false
    let cancel = () => {}
    void document.getPage(page + 1).then((loaded) => {
      if (cancelled) return
      const full = loaded.getViewport({ scale: 1 })
      const viewport = loaded.getViewport({ scale: width / full.width })
      setRatio(full.height / full.width)
      const canvas = score.current!
      canvas.width = width
      canvas.height = Math.round(viewport.height)
      const task = loaded.render({ canvas, viewport })
      cancel = () => task.cancel()
      task.promise.catch((error: Error) => { if (error.name !== "RenderingCancelledException") console.error(error) })
    })
    return () => { cancelled = true; cancel() }
  }, [document, page, near, width])

  useEffect(() => {
    if (!near || width === 0) return
    const canvas = ink.current!
    canvas.width = width
    canvas.height = Math.round(width * ratio)
    drawStrokes(canvas.getContext("2d")!, strokes, width)
  }, [strokes, near, width, ratio])

  return (
    <div ref={(element) => { box.current = element; register(element) }} className="page" style={{ aspectRatio: `1 / ${ratio}` }} aria-label={label} role="img">
      {near && <><canvas ref={score} /><canvas ref={ink} /></>}
    </div>
  )
}
