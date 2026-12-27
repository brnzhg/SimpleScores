# Library format

The Android app and the web app share this format, on disk and on Google Drive. The Kotlin version is
`android/app/src/main/kotlin/io/github/brnzhg/simplescores/data/Model.kt`; change both together.

```
pdfs/<sha256>.pdf                       never modified; identical files are stored once
pieces/<piece id>/piece.json
pieces/<piece id>/markings/<set id>.json
tags.json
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
| `bookmarks` | List of `{ id, page, title, sub }`. Shown by page, then in list order. `sub` marks an item under the nearest earlier bookmark without it. |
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

## tags.json

One file for the whole library, made when the first tag is pinned: `format`, `pinned` (tags in the order to show them) and `updatedAt`. A tag can stay pinned while no piece has it.

## In Google Drive

Both apps ask only for the `drive.file` permission, so they see nothing but the files they made.

- Each file carries its path from above in a Drive property named `path`. Names and folders in Drive are for people to read and can be changed freely; the apps ignore them.
- Two folders are made, marked with a `folder` property: `root` ("SimpleScores", for the PDFs) and `data` ("App data (please don't edit)", inside it, for the JSON).
- If two files have the same `path`, everyone uses the older.
- PDFs are uploaded before the first piece that needs them. Files are moved to Drive's trash, never deleted outright.

## Sync

The tablet keeps a full copy and remembers the MD5 of every file as of the last sync.

- Changed on one side only: copy it across.
- `piece.json` or `tags.json` changed on both sides: the later `updatedAt` wins, except that `purged` always wins.
- Markings changed on both sides: keep both, ours as a new set named after the device. If one side deleted the set and the other drew on it, the drawing wins.
- A file that is missing is put back. Only `deletedAt` or `purged` means something was deleted.
- Files that are damaged, or whose `format` is newer than the app knows, are left alone.

The web app keeps no library of its own. It reads from Drive, and fetches a piece's latest version just before changing it. It never writes markings, except to trash those of a purged piece.

`docs/examples` holds one file of each kind. Both apps are tested against them.
