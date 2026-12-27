import { type ReactNode, useEffect, useId, useRef, useState } from "react"
import { type TagEditor, useTagEditor } from "./tags"

/** Chosen tags with a box to add more. Enter adds the highlighted suggestion, and tags can be dragged into order. */
export function TagField({ editor, autoFocus = false, label = "Add a tag" }: { editor: TagEditor; autoFocus?: boolean; label?: string }) {
  const { tags, setTags, text, options } = editor
  const [dragged, setDragged] = useState<string>()
  const [highlighted, setHighlighted] = useState(0)
  const input = useRef<HTMLInputElement>(null)
  const list = useId()
  const current = text.trim() || highlighted > 0 ? Math.min(highlighted, options.length - 1) : -1

  const move = (tag: string, to: number) => {
    if (to >= 0 && to < tags.length) setTags(tags.filter((t) => t !== tag).toSpliced(to, 0, tag))
  }
  const add = (tag: string) => {
    editor.add(tag)
    setHighlighted(0)
    input.current!.focus()
  }

  const onKeyDown = (event: React.KeyboardEvent) => {
    if (event.nativeEvent.isComposing) return
    if (event.key === "Enter" && (text.trim() || current >= 0)) {
      // With nothing typed, Enter is left to the form.
      event.preventDefault()
      if (options[current]) add(options[current].tag)
    } else if (event.key === "ArrowDown" && options.length > 0) {
      event.preventDefault()
      setHighlighted(Math.min(current + 1, options.length - 1))
    } else if (event.key === "ArrowUp" && options.length > 0) {
      event.preventDefault()
      setHighlighted(Math.max(current - 1, 0))
    } else if (event.key === "Backspace" && text === "" && tags.length > 0) {
      setTags(tags.slice(0, -1))
    }
  }

  return (
    <div className="tagField">
      <div className="tokens" onClick={(e) => { if (e.target === e.currentTarget) input.current!.focus() }}>
        {tags.map((tag, i) => (
          <span
            key={tag} className={dragged === tag ? "token lifted" : "token"} draggable title="Drag to reorder"
            onDragStart={(e) => { e.dataTransfer.effectAllowed = "move"; e.dataTransfer.setData("text/plain", tag); setDragged(tag) }}
            onDragEnd={() => setDragged(undefined)}
            onDragOver={(e) => {
              if (dragged === undefined) return
              e.preventDefault()
              const from = tags.indexOf(dragged)
              const box = e.currentTarget.getBoundingClientRect()
              // Only past halfway, or tags of different widths would swap back and forth.
              const past = e.clientX > box.left + box.width / 2
              if (from !== i && (from < i ? past : !past)) move(dragged, i)
            }}
            onDrop={(e) => e.preventDefault()}
          >
            {tag}
            <button
              type="button" aria-label={`Remove ${tag}`} title="Remove (arrow keys reorder)"
              onClick={() => { setTags(tags.filter((t) => t !== tag)); input.current!.focus() }}
              onKeyDown={(e) => {
                if (e.key === "ArrowLeft") move(tag, i - 1)
                if (e.key === "ArrowRight") move(tag, i + 1)
              }}
            >✕</button>
          </span>
        ))}
        <input
          ref={input} value={text} autoFocus={autoFocus} placeholder={label} aria-label={label}
          role="combobox" aria-expanded={options.length > 0} aria-controls={list} aria-autocomplete="list" autoComplete="off"
          aria-activedescendant={current >= 0 ? `${list}-${current}` : undefined}
          onChange={(e) => { editor.type(e.target.value); setHighlighted(0) }} onKeyDown={onKeyDown}
        />
      </div>
      <div className="options" id={list} role="listbox" aria-label="Suggested tags">
        {options.map((option, i) => (
          <button
            key={option.tag} id={`${list}-${i}`} type="button" role="option" tabIndex={-1} aria-selected={i === current} className="tag"
            // Keeps the cursor in the box.
            onMouseDown={(e) => e.preventDefault()} onClick={() => add(option.tag)}
          >{option.isNew ? `+ New tag “${option.tag}”` : option.tag}</button>
        ))}
      </div>
    </div>
  )
}

/** Closing it, however that's done, keeps the changes. */
export function TagsDialog({ title, label, initial, known, allowNew = true, onDone, children }: {
  title: string
  label?: string
  initial: ReadonlyArray<string>
  known: ReadonlyArray<string>
  allowNew?: boolean
  onDone: (tags: ReadonlyArray<string>) => void
  children?: ReactNode
}) {
  const dialog = useRef<HTMLDialogElement>(null)
  const editor = useTagEditor(initial, known, allowNew)
  useEffect(() => { dialog.current!.showModal() }, [])
  return (
    <dialog ref={dialog} onClose={() => onDone(editor.tags)} aria-label={title}>
      <form onSubmit={(e) => { e.preventDefault(); onDone(editor.finished()) }}>
        <h2>{title}</h2>
        {children}
        <TagField editor={editor} autoFocus {...(label ? { label } : {})} />
        <div className="buttons"><button className="primary">Done</button></div>
      </form>
    </dialog>
  )
}
