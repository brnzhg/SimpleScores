import { Schema } from "effect"
import { describe, expect, it } from "vitest"
import markings from "../../docs/examples/markings.json"
import piece from "../../docs/examples/piece.json"
import tags from "../../docs/examples/tags.json"
import { inOrder, MarkingSet, matches, parsePath, Piece, PinnedTags, titleFromFileName } from "../src/format"
import { addTags, pinnedInUse, suggestedTags, tagOptions, tagsByUse } from "../src/tags"

describe("format", () => {
  it("reads and writes the shared examples unchanged", () => {
    expect(Schema.encodeSync(Piece)(Schema.decodeUnknownSync(Piece)(piece))).toEqual(piece)
    expect(Schema.encodeSync(MarkingSet)(Schema.decodeUnknownSync(MarkingSet)(markings))).toEqual(markings)
    expect(Schema.encodeSync(PinnedTags)(Schema.decodeUnknownSync(PinnedTags)(tags))).toEqual(tags)
  })

  it("fills in what an older file leaves out", () => {
    const old = { id: "x", title: "T", pdf: { sha256: "0", pageCount: 2 }, createdAt: 1, updatedAt: 1 }
    expect(Schema.decodeUnknownSync(Piece)(old)).toMatchObject({ format: 1, bookmarks: [], tags: [], purged: false })
  })

  it("only accepts its own paths", () => {
    const id = piece.id
    expect(parsePath(`pieces/${id}/piece.json`)).toEqual({ kind: "piece", id })
    expect(parsePath(`pieces/${id}/markings/${markings.id}.json`)).toEqual({ kind: "markings", pieceId: id, id: markings.id })
    expect(parsePath(`pdfs/${piece.pdf.sha256}.pdf`)?.kind).toBe("pdf")
    for (const bad of ["pieces/../piece.json", "pdfs/x.pdf", `x/pieces/${id}/piece.json`, ""]) expect(parsePath(bad)).toBeUndefined()
  })

  it("tidies names and bookmarks as the Android app does", () => {
    expect(titleFromFileName("Bach_Partita__No.2.PDF")).toBe("Bach Partita No.2")
    expect(titleFromFileName(".pdf")).toBe("Untitled")
    const mark = (page: number, title: string) => ({ id: title, page, title, sub: false })
    expect(inOrder([mark(5, "b"), mark(2, "a"), mark(5, "c")]).map((b) => b.title)).toEqual(["a", "b", "c"])
  })

  it("tidies, spells and ranks tags as the Android app does", () => {
    expect(addTags([], " Bach, solo   violin,, bach ", [])).toEqual(["Bach", "solo violin"])
    expect(addTags(["duo"], "bach, DUO", ["Bach"])).toEqual(["duo", "Bach"])
    const known = ["violoncello", "solo violin", "solo", "Recital"]
    const offers = (text: string, chosen: string[] = []) => tagOptions(text, known, chosen).map((o) => (o.isNew ? `+${o.tag}` : o.tag))
    expect(offers(" ")).toEqual(known)
    expect(offers("sol")).toEqual(["solo violin", "solo", "+sol"])
    expect(offers("Solo")).toEqual(["solo", "solo violin"])
    expect(offers("cello")).toEqual(["+cello", "violoncello"])
    expect(offers("solo", ["solo"])).toEqual(["solo violin"])
    expect(offers("duo")).toEqual(["+duo"])
    const tagged = (...tags: string[]) => ({ ...Schema.decodeUnknownSync(Piece)(piece), tags })
    expect(tagsByUse([tagged("Solo", "bach"), tagged("solo", "Duo"), tagged("solo")])).toEqual(["solo", "bach", "Duo"])
  })

  it("puts pinned tags first, in their own order", () => {
    const pinned = ["quartet", "unused", "duo"]
    expect(pinnedInUse(pinned, ["duo", "Quartet", "solo"])).toEqual(["Quartet", "duo"])
    expect(suggestedTags(pinned, ["solo", "Quartet", "duo"])).toEqual(["quartet", "unused", "duo", "solo"])
    expect(tagOptions("new", ["solo"], [], false)).toEqual([])
  })

  it("searches bookmarks, and needs every tag", () => {
    const p = Schema.decodeUnknownSync(Piece)(piece)
    expect(matches(p, "flesch thirds", new Set())).toBe(true)
    expect(matches(p, "flesch sixths", new Set())).toBe(false)
    expect(matches(p, "", new Set(["scales", "daily"]))).toBe(true)
    expect(matches(p, "", new Set(["scales", "other"]))).toBe(false)
  })
})
