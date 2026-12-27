import { Effect, Schema } from "effect"
import { createStore, get, set } from "idb-keyval"
import { Drive, type Entry } from "./drive"
import {
  FORMAT_VERSION, MarkingSet, parsePath, pdfPath, Piece, piecePath, PinnedTags, TAGS_PATH, titleFromFileName,
} from "./format"

/** A readable piece, with the Drive file it came from. */
export interface PieceFile { piece: Piece; entry: Entry }

export interface Library {
  pieces: PieceFile[]
  pdfs: ReadonlyMap<string, Entry>
  markings: ReadonlyMap<string, Entry[]>
  /** Includes tags no piece has at the moment. */
  pinned: ReadonlyArray<string>
  /** Files that are damaged or need a newer version of the app. They are never written to. */
  unreadable: number
  /** Differs whenever anything in Drive does. */
  version: string
}

export class LibraryError extends Schema.TaggedError<LibraryError>()("LibraryError", { message: Schema.String }) {}

const encodePiece = Schema.encodeSync(Piece)
const decoder = new TextDecoder()

const readJson = Effect.fn("readJson")(function*(entry: Entry) {
  const drive = yield* Drive
  const store = cache()
  // Keyed by content, so an entry can't go stale.
  const cached = store && (yield* Effect.promise(() => get<string>(entry.md5, store).catch(() => undefined)))
  if (cached !== undefined) return cached
  const text = decoder.decode(yield* drive.read(entry.id))
  if (store) yield* Effect.promise(() => set(entry.md5, text, store).catch(() => {}))
  return text
})

let store: ReturnType<typeof createStore> | undefined
function cache() {
  if (typeof indexedDB === "undefined") return undefined
  return (store ??= createStore("simplescores", "files"))
}

const parse = <S extends Schema.ConstraintDecoder<unknown>>(schema: S, text: string): S["Type"] | undefined => {
  try {
    const value: S["Type"] = Schema.decodeUnknownSync(schema)(JSON.parse(text))
    return (value as { format: number }).format <= FORMAT_VERSION ? value : undefined
  } catch {
    return undefined
  }
}

export const load = Effect.fn("load")(function*() {
  const drive = yield* Drive
  const pdfs = new Map<string, Entry>()
  const markings = new Map<string, Entry[]>()
  const pieceEntries = new Map<string, Entry>()
  const seen = new Set<string>()
  let tagsEntry: Entry | undefined
  const entries = yield* drive.list()
  for (const entry of entries) {
    const path = parsePath(entry.path)
    // If two devices made the same file, everyone uses the older.
    if (!path || seen.has(entry.path)) continue
    seen.add(entry.path)
    if (path.kind === "pdf") pdfs.set(path.sha256, entry)
    else if (path.kind === "piece") pieceEntries.set(path.id, entry)
    else if (path.kind === "tags") tagsEntry = entry
    else markings.set(path.pieceId, [...(markings.get(path.pieceId) ?? []), entry])
  }
  const parsed = yield* Effect.forEach([...pieceEntries], ([id, entry]) =>
    readJson(entry).pipe(Effect.map((text) => {
      const piece = parse(Piece, text)
      return piece?.id === id ? { piece, entry } : undefined
    })), { concurrency: 8 })
  const pieces = parsed.filter((p) => p !== undefined)
  const pinned = tagsEntry ? parse(PinnedTags, yield* readJson(tagsEntry))?.pinned ?? [] : []
  return {
    pieces: pieces.filter((p) => !p.piece.purged), pdfs, markings, pinned, unreadable: parsed.length - pieces.length,
    // Drive makes a PDF's thumbnail a little after it arrives, at an address that keeps changing.
    version: entries.map((e) => `${e.id} ${e.md5} ${e.thumbnail !== undefined}`).join(),
  } satisfies Library
})

export const readMarkings = Effect.fn("readMarkings")(function*(library: Library, pieceId: string) {
  const texts = yield* Effect.forEach(library.markings.get(pieceId) ?? [], readJson, { concurrency: 8 })
  return texts.map((text) => parse(MarkingSet, text))
    .filter((set) => set !== undefined)
    .filter((set) => set.deletedAt === undefined && set.pieceId === pieceId)
    .toSorted((a, b) => a.createdAt - b.createdAt)
})

export const readPdf = Effect.fn("readPdf")(function*(library: Library, piece: Piece) {
  const entry = library.pdfs.get(piece.pdf.sha256)
  if (!entry) return yield* new LibraryError({ message: "This score's PDF hasn't been uploaded yet. Open SimpleScores on the tablet it was added from." })
  return yield* (yield* Drive).read(entry.id)
})

const writePiece = (piece: Piece, original: string | undefined): string => {
  // Fields this version doesn't know about are kept.
  const { pages: _pages, deletedAt: _deletedAt, ...unknown } = original ? JSON.parse(original) : {}
  return JSON.stringify({ ...unknown, ...encodePiece(piece) })
}

/** Applies a change to the piece as it is in Drive now, which may be newer than what's on screen. */
export const updatePiece = Effect.fn("updatePiece")(function*(id: string, change: (piece: Piece) => Piece) {
  const drive = yield* Drive
  const entry = (yield* drive.list()).find((e) => e.path === piecePath(id))
  if (!entry) return yield* new LibraryError({ message: "This piece is no longer in your Drive." })
  const text = yield* readJson(entry)
  const current = parse(Piece, text)
  if (!current || current.purged) return yield* new LibraryError({ message: "This piece was changed or deleted on another device." })
  const changed = { ...change(current), updatedAt: Math.max(Date.now(), current.updatedAt + 1) }
  yield* drive.update(entry.id, writePiece(changed, text))
})

export const setPinnedTags = Effect.fn("setPinnedTags")(function*(pinned: ReadonlyArray<string>) {
  const drive = yield* Drive
  const entry = (yield* drive.list()).find((e) => e.path === TAGS_PATH)
  const text = entry ? yield* readJson(entry) : "{}"
  const current = entry && parse(PinnedTags, text)
  if (entry && !current) return yield* new LibraryError({ message: "Pinned tags couldn't be read. They may be from a newer version of the app." })
  const updatedAt = Math.max(Date.now(), (current?.updatedAt ?? 0) + 1)
  const content = JSON.stringify({ ...JSON.parse(text), format: FORMAT_VERSION, pinned, updatedAt } satisfies PinnedTags)
  if (entry) yield* drive.update(entry.id, content)
  else yield* drive.create(TAGS_PATH, "Pinned tags.json", new Blob([content], { type: "application/json" }))
})

export const purgePiece = Effect.fn("purgePiece")(function*(id: string) {
  const drive = yield* Drive
  yield* updatePiece(id, (p) => ({ ...p, purged: true }))
  // Looked at afresh, in case another piece has started using the PDF.
  const library = yield* load()
  for (const entry of library.markings.get(id) ?? []) yield* drive.trash(entry.id)
  return library
})

/** Trashes a purged piece's PDF, unless another piece uses it or might. */
export const trashUnusedPdf = Effect.fn("trashUnusedPdf")(function*(library: Library, sha256: string) {
  const entry = library.pdfs.get(sha256)
  if (!entry || library.unreadable > 0 || library.pieces.some((p) => p.piece.pdf.sha256 === sha256)) return
  yield* (yield* Drive).trash(entry.id)
})

const newPiece = (title: string, sha256: string, pageCount: number): Piece => {
  const now = Date.now()
  return {
    format: FORMAT_VERSION, id: crypto.randomUUID(), title, composer: "", tags: [], pdf: { sha256, pageCount },
    cropMargins: false, bookmarks: [], createdAt: now, updatedAt: now, purged: false,
  }
}

const createPiece = Effect.fn("createPiece")(function*(piece: Piece) {
  const content = new Blob([writePiece(piece, undefined)], { type: "application/json" })
  yield* (yield* Drive).create(piecePath(piece.id), `${piece.title} - details.json`, content)
  return piece
})

/** Adds a PDF, or finds the active piece that already has it. [countPages] rejects if it isn't a usable PDF. */
export const addPdf = Effect.fn("addPdf")(function*(library: Library, file: File, countPages: (data: ArrayBuffer) => Promise<number>) {
  const unusable = () => new LibraryError({ message: `“${file.name}” isn't a PDF that can be opened. It may be damaged or need a password.` })
  const data = yield* Effect.tryPromise({ try: () => file.arrayBuffer(), catch: unusable })
  const hash = yield* Effect.promise(() => crypto.subtle.digest("SHA-256", data))
  const sha256 = [...new Uint8Array(hash)].map((b) => b.toString(16).padStart(2, "0")).join("")
  const existing = library.pieces.find((p) => p.piece.pdf.sha256 === sha256 && p.piece.deletedAt === undefined)
  if (existing) return { piece: existing.piece, isNew: false }
  const pageCount = yield* Effect.tryPromise({ try: () => countPages(data), catch: unusable })
  const title = titleFromFileName(file.name)
  // The PDF goes first, so that no device sees a piece without one.
  if (!library.pdfs.has(sha256)) {
    yield* (yield* Drive).create(pdfPath(sha256), `${title}.pdf`, new Blob([file], { type: "application/pdf" }))
  }
  return { piece: yield* createPiece(newPiece(title, sha256, pageCount)), isNew: true }
})

/** Another piece from the same PDF, for books that hold several. */
export const addFromSamePdf = (source: Piece) => {
  const { deletedAt: _, ...rest } = source
  const now = Date.now()
  return createPiece({ ...rest, id: crypto.randomUUID(), title: `${source.title} (copy)`, createdAt: now, updatedAt: now })
}
