import { useEffect, useRef, useState } from "react"
import { type Bookmark, inOrder, pageRange, type Piece } from "./format"
import { TagField } from "./TagField"
import { useTagEditor } from "./tags"

/** Page numbers are shown as the tablet shows them: counted from the start of the piece. */
export function EditDialog({ piece, knownTags, onClose, onSave }: {
  piece: Piece
  knownTags: ReadonlyArray<string>
  onClose: () => void
  onSave: (change: (piece: Piece) => Piece) => void
}) {
  const dialog = useRef<HTMLDialogElement>(null)
  useEffect(() => { dialog.current!.showModal() }, [])
  const count = piece.pdf.pageCount
  const [title, setTitle] = useState(piece.title)
  const [composer, setComposer] = useState(piece.composer)
  const tags = useTagEditor(piece.tags, knownTags)
  const [first, setFirst] = useState(pageRange(piece).first + 1)
  const [last, setLast] = useState(pageRange(piece).last + 1)
  const [bookmarks, setBookmarks] = useState<Bookmark[]>(() => inOrder(piece.bookmarks))
  const bookmarksChanged = useRef(false)
  const [touched, setTouched] = useState<ReadonlySet<string>>(new Set())

  const whole = Number.isInteger(first) && Number.isInteger(last)
  const rangeOk = whole && first >= 1 && first <= last && last <= count
  // Bookmarks elsewhere in the PDF are kept, but only listed if they were moved there just now.
  const outside = (b: Bookmark) => b.page < first - 1 || b.page > last - 1
  const listed = bookmarks.filter((b) => !outside(b) || touched.has(b.id))
  const hidden = bookmarks.length - listed.length
  const bookmarksOk = listed.every((b) => b.title.trim() !== "" && Number.isInteger(b.page) && !outside(b))
  const valid = title.trim() !== "" && rangeOk && bookmarksOk

  const change = (next: Bookmark[]) => { bookmarksChanged.current = true; setBookmarks(next) }
  const edit = (id: string, patch: Partial<Bookmark>) => {
    setTouched(new Set([...touched, id]))
    change(bookmarks.map((b) => (b.id === id ? { ...b, ...patch } : b)))
  }
  const add = () => {
    const previous = listed.at(-1)
    const number = /\d{1,6}$/.exec(previous?.title ?? "")?.[0]
    change([...bookmarks, {
      id: crypto.randomUUID(), page: previous?.page ?? first - 1, sub: previous?.sub ?? false,
      title: number ? previous!.title.slice(0, -number.length) + (Number(number) + 1) : "",
    }])
  }

  const save = () => {
    onSave((current) => {
      const { pages: _, ...rest } = current
      return {
        ...rest, title: title.trim(), composer: composer.trim(), tags: tags.finished(),
        ...(first === 1 && last === count ? {} : { pages: { first: first - 1, last: last - 1 } }),
        // Untouched bookmarks are left as they are now, in case a tablet has added some meanwhile.
        bookmarks: bookmarksChanged.current ? inOrder(bookmarks.map((b) => ({ ...b, title: b.title.trim() }))) : current.bookmarks,
      }
    })
  }

  return (
    <dialog ref={dialog} onClose={onClose} aria-label="Piece details">
      <form method="dialog" noValidate onSubmit={(e) => { e.preventDefault(); if (valid) save() }}>
        <h2>Piece details</h2>
        <label>Title<input value={title} autoFocus onFocus={(e) => e.target.select()} onChange={(e) => setTitle(e.target.value)} /></label>
        <label>Composer<input value={composer} onChange={(e) => setComposer(e.target.value)} /></label>
        <div className="label">Tags</div>
        <TagField editor={tags} />
        {count > 1 && (
          <div className="row">
            <label>First page<input type="number" min={1} max={count} value={Number.isNaN(first) ? "" : first} onChange={(e) => setFirst(e.target.valueAsNumber)} /></label>
            <label>Last page<input type="number" min={1} max={count} value={Number.isNaN(last) ? "" : last} onChange={(e) => setLast(e.target.valueAsNumber)} /></label>
            <span className={rangeOk ? "quiet" : "danger"}>The PDF has {count} pages</span>
          </div>
        )}
        <fieldset>
          <legend>Bookmarks</legend>
          {listed.map((b) => (
            <div key={b.id} className={b.sub ? "bookmark sub" : "bookmark"}>
              <input aria-label="Bookmark name" value={b.title} placeholder="Name" onChange={(e) => edit(b.id, { title: e.target.value })} />
              <input
                aria-label={`Page of ${b.title}`} type="number" min={1} max={last - first + 1} value={Number.isNaN(b.page) || !whole ? "" : b.page - first + 2}
                onChange={(e) => edit(b.id, { page: e.target.valueAsNumber + first - 2 })}
              />
              <button type="button" aria-pressed={b.sub} title="Put under the heading above" onClick={() => edit(b.id, { sub: !b.sub })}>Indent</button>
              <button type="button" aria-label={`Remove ${b.title}`} onClick={() => change(bookmarks.filter((x) => x.id !== b.id))}>✕</button>
            </div>
          ))}
          <button type="button" disabled={!rangeOk} onClick={add}>Add bookmark</button>
          {rangeOk && !bookmarksOk && <p className="danger">Each bookmark needs a name and a page from 1 to {last - first + 1}.</p>}
          {hidden > 0 && <p className="quiet">{hidden} more on pages outside this piece</p>}
        </fieldset>
        <div className="buttons">
          <button type="button" onClick={onClose}>Cancel</button>
          <button className="primary" disabled={!valid}>Save</button>
        </div>
      </form>
    </dialog>
  )
}
