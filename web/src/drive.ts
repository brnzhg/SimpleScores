import { Context, Effect, Layer, Schedule, Schema } from "effect"

export class DriveError extends Schema.TaggedError<DriveError>()("DriveError", {
  message: Schema.String,
  retryable: Schema.Boolean,
}) {}

/** The token has run out. */
export class SignInNeeded extends Schema.TaggedError<SignInNeeded>()("SignInNeeded", {}) {}

type Failure = DriveError | SignInNeeded

const DriveFile = Schema.Struct({
  id: Schema.String,
  md5Checksum: Schema.optionalKey(Schema.String),
  properties: Schema.optionalKey(Schema.Record(Schema.String, Schema.String)),
  thumbnailLink: Schema.optionalKey(Schema.String),
})
const FileList = Schema.Struct({ files: Schema.Array(DriveFile), nextPageToken: Schema.optionalKey(Schema.String) })
const About = Schema.Struct({ user: Schema.Struct({ emailAddress: Schema.optionalKey(Schema.String) }) })

export interface Entry { id: string; path: string; md5: string; thumbnail: string | undefined }

const API = "https://www.googleapis.com/drive/v3"
const UPLOAD = "https://www.googleapis.com/upload/drive/v3/files"
const json = { "Content-Type": "application/json; charset=UTF-8" }

/**
 * The library's files in Google Drive, laid out as the Android app does it (see DriveRemote.kt):
 * each file has its path in a `path` property, and the folders are only there to be tidy.
 */
export class Drive extends Context.Service<Drive, {
  email(): Effect.Effect<string | undefined, Failure>
  /** Oldest first. */
  list(): Effect.Effect<Entry[], Failure>
  read(id: string): Effect.Effect<ArrayBuffer, Failure>
  create(path: string, name: string, content: Blob): Effect.Effect<void, Failure>
  update(id: string, content: string): Effect.Effect<void, Failure>
  trash(id: string): Effect.Effect<void, Failure>
}>()("simplescores/Drive") {
  static layer(token: () => string | undefined) {
    return Layer.sync(Drive, () => {
      let folders: Record<string, string> = {}

      const attempt = Effect.fnUntraced(function*(url: string, init: RequestInit): Effect.fn.Return<Response, Failure> {
        const current = token()
        if (!current) return yield* new SignInNeeded()
        const response = yield* Effect.tryPromise({
          try: (signal) => fetch(url, { ...init, signal, headers: { ...init.headers, Authorization: `Bearer ${current}` } }),
          catch: () => new DriveError({ message: "Couldn't reach Google Drive. Check your connection.", retryable: true }),
        })
        if (response.ok) return response
        if (response.status === 401) return yield* new SignInNeeded()
        const body = yield* Effect.promise(() => response.text().catch(() => ""))
        const retryable = response.status === 429 || response.status >= 500 || (response.status === 403 && /rateLimit/i.test(body))
        return yield* new DriveError({ message: `Google Drive answered ${response.status}. ${body.slice(0, 300)}`, retryable })
      })

      const request = (url: string, init: RequestInit = {}) =>
        attempt(url, init).pipe(Effect.retry({
          schedule: Schedule.exponential("500 millis"),
          times: 3,
          while: (e: Failure) => e._tag === "DriveError" && e.retryable,
        }))

      const decode = <S extends Schema.ConstraintDecoder<unknown>>(schema: S) => (response: Response) =>
        Effect.tryPromise({
          try: async () => Schema.decodeUnknownSync(schema)(await response.json()),
          catch: () => new DriveError({ message: "Google Drive sent something unexpected.", retryable: false }),
        })

      const list = Effect.fn("Drive.list")(function*() {
        const files: Array<typeof DriveFile.Type> = []
        let page: string | undefined
        do {
          const query = new URLSearchParams({
            q: "trashed = false", orderBy: "createdTime", pageSize: "1000",
            fields: "nextPageToken,files(id,md5Checksum,properties,thumbnailLink)",
            ...(page ? { pageToken: page } : {}),
          })
          const result = yield* request(`${API}/files?${query}`).pipe(Effect.flatMap(decode(FileList)))
          files.push(...result.files)
          page = result.nextPageToken
        } while (page)
        folders = {}
        for (const f of files) if (f.properties?.folder) folders[f.properties.folder] ??= f.id
        return files.flatMap((f): Entry[] => f.properties?.path && f.md5Checksum
          ? [{ id: f.id, path: f.properties.path, md5: f.md5Checksum, thumbnail: f.thumbnailLink }]
          : [])
      })

      const folder = (kind: "root" | "data"): Effect.Effect<string, Failure> => Effect.gen(function*() {
        const known = folders[kind]
        if (known) return known
        const parents = kind === "data" ? [yield* folder("root")] : undefined
        const created = yield* request(`${API}/files?fields=id`, {
          method: "POST", headers: json,
          body: JSON.stringify({
            name: kind === "root" ? "SimpleScores" : "App data (please don't edit)",
            mimeType: "application/vnd.google-apps.folder", properties: { folder: kind }, ...(parents ? { parents } : {}),
          }),
        }).pipe(Effect.flatMap(decode(DriveFile)))
        folders[kind] = created.id
        return created.id
      })

      return {
        email: () => request(`${API}/about?fields=user(emailAddress)`).pipe(
          Effect.flatMap(decode(About)), Effect.map((a) => a.user.emailAddress),
        ),
        list,
        read: (id) => request(`${API}/files/${encodeURIComponent(id)}?alt=media`).pipe(
          Effect.flatMap((response) => Effect.tryPromise({
            try: () => response.arrayBuffer(),
            catch: () => new DriveError({ message: "The download was interrupted.", retryable: true }),
          })),
        ),
        create: Effect.fn("Drive.create")(function*(path, name, content) {
          const parents = [yield* folder(path.startsWith("pdfs/") ? "root" : "data")]
          // Ask for an address, then send the file there.
          const session = yield* request(`${UPLOAD}?uploadType=resumable&fields=id`, {
            method: "POST", headers: { ...json, "X-Upload-Content-Type": content.type },
            body: JSON.stringify({ name, parents, properties: { path } }),
          })
          const address = session.headers.get("Location")
          if (!address) return yield* new DriveError({ message: "Google Drive gave no upload address.", retryable: false })
          yield* request(address, { method: "PUT", headers: { "Content-Type": content.type }, body: content })
        }),
        update: (id, content) =>
          request(`${UPLOAD}/${encodeURIComponent(id)}?uploadType=media&fields=id`, { method: "PATCH", headers: json, body: content }).pipe(Effect.asVoid),
        trash: (id) =>
          request(`${API}/files/${encodeURIComponent(id)}?fields=id`, { method: "PATCH", headers: json, body: JSON.stringify({ trashed: true }) }).pipe(Effect.asVoid),
      }
    })
  }
}
