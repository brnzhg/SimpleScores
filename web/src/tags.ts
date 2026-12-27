import { useState } from "react"
import type { Piece } from "./format"

/* The same rules as the tablet's Tags.kt. */

/** Something the tag box offers: a tag from the library, or a new one. */
export interface TagOption { tag: string; isNew: boolean }

const same = (a: string, b: string) => a.toLowerCase() === b.toLowerCase()
const has = (tags: ReadonlyArray<string>, tag: string) => tags.some((t) => same(t, tag))
const tidy = (text: string) => text.replaceAll(",", " ").trim().replace(/\s+/g, " ")

/** Every tag in use, the most used first. Spellings that differ only in case count as one. */
export function tagsByUse(pieces: ReadonlyArray<Piece>): string[] {
  const groups = Map.groupBy(pieces.flatMap((p) => p.tags), (tag) => tag.toLowerCase())
  return [...groups].toSorted(([a, x], [b, y]) => y.length - x.length || (a < b ? -1 : 1)).map(([, uses]) => {
    const spellings = [...Map.groupBy(uses, (tag) => tag)]
    return spellings.reduce((best, next) => (next[1].length > best[1].length ? next : best))[0]
  })
}

/** What to suggest when tagging a piece: pinned tags, then the rest by use. */
export const suggestedTags = (pinned: ReadonlyArray<string>, used: ReadonlyArray<string>) => addTags(pinned, used.join(), [])

/** The pinned ones among `tags`, in the order they were pinned. */
export const pinnedInUse = (pinned: ReadonlyArray<string>, tags: ReadonlyArray<string>) =>
  pinned.flatMap((pin) => tags.filter((tag) => same(pin, tag)))

/**
 * What to offer once `text` is typed. Enter takes the first, so tags that start with the text come
 * before making a new one, and tags that merely contain it come after.
 */
export function tagOptions(text: string, known: ReadonlyArray<string>, chosen: ReadonlyArray<string>, allowNew = true): TagOption[] {
  const typed = tidy(text)
  const lower = typed.toLowerCase()
  const old = (tag: string): TagOption => ({ tag, isNew: false })
  const free = known.filter((tag) => !has(chosen, tag))
  if (!typed) return free.map(old)
  const starts = (tag: string) => tag.toLowerCase().startsWith(lower)
  const exact = free.filter((tag) => same(tag, typed))
  return [
    ...exact.map(old),
    ...free.filter((tag) => starts(tag) && !same(tag, typed)).map(old),
    ...(allowNew && exact.length === 0 && !has(chosen, typed) ? [{ tag: typed, isNew: true }] : []),
    ...free.filter((tag) => !starts(tag) && tag.toLowerCase().includes(lower)).map(old),
  ]
}

/** Adds comma-separated tags as typed, but in the spelling the library already uses. */
export function addTags(chosen: ReadonlyArray<string>, text: string, known: ReadonlyArray<string>): string[] {
  return text.split(",").map(tidy).filter(Boolean).reduce<string[]>(
    (tags, typed) => (has(tags, typed) ? tags : [...tags, known.find((t) => same(t, typed)) ?? typed]), [...chosen])
}

export type TagEditor = ReturnType<typeof useTagEditor>

/** The tags being edited, and what is typed in the box. */
export function useTagEditor(initial: ReadonlyArray<string>, known: ReadonlyArray<string>, allowNew = true) {
  const [tags, setTags] = useState<ReadonlyArray<string>>(initial)
  const [text, setText] = useState("")
  const options = tagOptions(text, known, tags, allowNew)
  return {
    tags, setTags, text, options,
    /** A comma adds what's before it just as typed. */
    type(value: string) {
      if (!allowNew) return setText(value)
      const comma = value.lastIndexOf(",")
      if (comma >= 0) setTags(addTags(tags, value.slice(0, comma), known))
      setText(value.slice(comma + 1).trimStart())
    },
    add(tag: string) {
      setTags(addTags(tags, tag, known))
      setText("")
    },
    /** The tags once anything still typed is added, as Enter would. */
    finished: () => (text.trim() && options[0] ? addTags(tags, options[0].tag, known) : tags),
  }
}
