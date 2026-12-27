import { Effect, Schema } from "effect"

/*
 * The library format, shared with the Android app. docs/format.md describes it, and both apps are
 * tested against docs/examples.
 */

export const FORMAT_VERSION = 1

const orElse = <S extends Schema.Constraint>(schema: S, value: S["Encoded"]) =>
  Schema.withDecodingDefaultKey<S>(Effect.succeed(value))(schema)

export const Bookmark = Schema.Struct({
  id: Schema.String,
  page: Schema.Number,
  title: Schema.String,
  sub: orElse(Schema.Boolean, false),
})
export type Bookmark = typeof Bookmark.Type

export const PageRange = Schema.Struct({ first: Schema.Number, last: Schema.Number })
export type PageRange = typeof PageRange.Type

export const Piece = Schema.Struct({
  format: orElse(Schema.Number, FORMAT_VERSION),
  id: Schema.String,
  title: Schema.String,
  composer: orElse(Schema.String, ""),
  tags: orElse(Schema.Array(Schema.String), []),
  pdf: Schema.Struct({ sha256: Schema.String, pageCount: Schema.Number }),
  pages: Schema.optionalKey(PageRange),
  cropMargins: orElse(Schema.Boolean, false),
  bookmarks: orElse(Schema.Array(Bookmark), []),
  createdAt: Schema.Number,
  updatedAt: Schema.Number,
  deletedAt: Schema.optionalKey(Schema.Number),
  purged: orElse(Schema.Boolean, false),
})
export type Piece = typeof Piece.Type

export const Stroke = Schema.Struct({
  id: Schema.String,
  tool: Schema.Literals(["pen", "highlighter"]),
  color: Schema.String,
  width: Schema.Number,
  /** x, y, pressure, milliseconds, and so on */
  points: Schema.Array(Schema.Number),
})
export type Stroke = typeof Stroke.Type

export const MarkingSet = Schema.Struct({
  format: orElse(Schema.Number, FORMAT_VERSION),
  id: Schema.String,
  pieceId: Schema.String,
  name: Schema.String,
  createdAt: Schema.Number,
  updatedAt: Schema.Number,
  deletedAt: Schema.optionalKey(Schema.Number),
  pages: orElse(Schema.Record(Schema.String, Schema.Array(Stroke)), {}),
})
export type MarkingSet = typeof MarkingSet.Type

const UUID = "[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}"

export type LibraryPath =
  | { kind: "pdf"; sha256: string }
  | { kind: "piece"; id: string }
  | { kind: "markings"; pieceId: string; id: string }

/** Undefined for anything that isn't ours. */
export function parsePath(path: string): LibraryPath | undefined {
  const pdf = /^pdfs\/([0-9a-f]{64})\.pdf$/.exec(path)
  if (pdf) return { kind: "pdf", sha256: pdf[1]! }
  const piece = new RegExp(`^pieces/(${UUID})/piece\\.json$`).exec(path)
  if (piece) return { kind: "piece", id: piece[1]! }
  const markings = new RegExp(`^pieces/(${UUID})/markings/(${UUID})\\.json$`).exec(path)
  if (markings) return { kind: "markings", pieceId: markings[1]!, id: markings[2]! }
  return undefined
}

export const pdfPath = (sha256: string) => `pdfs/${sha256}.pdf`
export const piecePath = (id: string) => `pieces/${id}/piece.json`

export const pageRange = (piece: Piece): PageRange => piece.pages ?? { first: 0, last: piece.pdf.pageCount - 1 }

export function titleFromFileName(name: string): string {
  return name.replace(/\.pdf$/i, "").replaceAll("_", " ").replace(/\s+/g, " ").trim() || "Untitled"
}

export function parseTags(text: string): string[] {
  const seen = new Set<string>()
  return text.split(",").map((t) => t.trim()).filter((t) => {
    const key = t.toLowerCase()
    if (!t || seen.has(key)) return false
    seen.add(key)
    return true
  })
}

/** Reading order. Several on one page keep the order they were added in. */
export const inOrder = (bookmarks: ReadonlyArray<Bookmark>): Bookmark[] => bookmarks.toSorted((a, b) => a.page - b.page)

export function matches(piece: Piece, query: string, tags: ReadonlySet<string>): boolean {
  const text = [piece.title, piece.composer, ...piece.tags, ...piece.bookmarks.map((b) => b.title)].join(" ").toLowerCase()
  return [...tags].every((t) => piece.tags.includes(t)) &&
    query.toLowerCase().split(/\s+/).every((word) => text.includes(word))
}
