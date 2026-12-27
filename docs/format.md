# Library format

The Android app and the web app share this format, on disk and on Google Drive. The Kotlin version is
`android/app/src/main/kotlin/io/github/brnzhg/simplescores/data/Model.kt`; change both together.

```
pdfs/<sha256>.pdf                       never modified; identical files are stored once
pieces/<piece id>/piece.json
pieces/<piece id>/markings/<set id>.json
```

There is no index file. Each app builds its list from the `piece.json` files, so two devices adding
pieces at the same time can't conflict.

IDs are UUIDs. Times are milliseconds since 1970. Page numbers are zero-based positions in the PDF, even
when a piece covers only part of it. Optional fields are left out when unset.

## piece.json

| Field | Meaning |
|---|---|
| `format` | `1`. Apps must not write to files with a higher number than they know. |
| `id`, `title`, `composer`, `tags` | |
| `pdf` | `{ sha256, pageCount }` |
| `pages` | `{ first, last }`, inclusive. Left out when the piece is the whole PDF. |
| `cropMargins` | |
| `createdAt`, `updatedAt` | |
| `deletedAt` | Set while the piece is in the trash. |
| `purged` | Permanently deleted. The file stays, so a device that was offline can't bring the piece back. |

## Markings

Each file is one named set. A piece can have several, and one is shown at a time.

| Field | Meaning |
|---|---|
| `format`, `id`, `pieceId`, `name`, `createdAt`, `updatedAt`, `deletedAt` | As above |
| `pages` | Page number to a list of strokes, in drawing order |

| Stroke field | Meaning |
|---|---|
| `id` | |
| `tool` | `pen` (width varies with pressure) or `highlighter` (drawn at 40% opacity) |
| `color` | `#rrggbb` |
| `width` | Fraction of the page's width |
| `points` | Flat list, four numbers per point: x, y, pressure (0 to 1), milliseconds since the stroke began |

Both x and y are fractions of the page's **width**, measured from the top left of the uncropped page.

## Sync (planned)

- Each device remembers the Drive version of every file it last synced, and whether it has changed it since.
- Changed on one side only: copy it across.
- `piece.json` changed on both sides: the later `updatedAt` wins, except that `purged` always wins.
- Markings changed on both sides: keep both, the second as a new set named after the device. Nothing is merged and nothing is lost.
