// Drives the built app in Chrome, with Google sign-in and Drive replaced by stand-ins.
// Usage: npm run build && npm run test:browser -- some.pdf [screenshot folder]
import assert from "node:assert/strict"
import { createHash } from "node:crypto"
import { readFileSync } from "node:fs"
import { basename } from "node:path"
import { chromium } from "playwright-core"
import { preview } from "vite"

const [pdf, shots] = process.argv.slice(2)
const files = []
let nextId = 1
const store = (meta, content) => { const f = { id: `f${nextId++}`, ...meta, content }; files.push(f); return f }
const live = (path) => files.filter((f) => !f.trashed && f.properties?.path === path)
const byKind = (part) => files.filter((f) => !f.trashed && f.properties?.path?.includes(part))
const md5 = (b) => createHash("md5").update(b).digest("hex")
const sessions = new Map()
let expired = false

async function drive(route) {
  const request = route.request()
  const url = new URL(request.url())
  const headers = { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Headers": "*", "Access-Control-Allow-Methods": "*", "Access-Control-Expose-Headers": "*, Location" }
  const send = (body, more = {}) => route.fulfill({ status: 200, headers: { ...headers, ...more }, ...(Buffer.isBuffer(body) ? { body } : { json: body }) })
  if (request.method() === "OPTIONS") return route.fulfill({ status: 204, headers })
  if (expired || request.headers().authorization !== "Bearer good") return route.fulfill({ status: 401, headers, body: "" })
  const id = /files\/([^/]+)$/.exec(url.pathname)?.[1]
  const file = files.find((f) => f.id === id)
  if (url.pathname.endsWith("/about")) return send({ user: { emailAddress: "someone@example.com" } })
  if (url.pathname.includes("/upload/")) {
    if (request.method() === "PATCH") { file.content = request.postDataBuffer(); return send({ id }) }
    if (request.method() === "PUT") return send({ id: store(sessions.get(url.searchParams.get("upload_id")), request.postDataBuffer()).id })
    const session = String(sessions.size + 1)
    sessions.set(session, request.postDataJSON())
    return send({}, { Location: `${url.origin}${url.pathname}?uploadType=resumable&upload_id=${session}` })
  }
  if (request.method() === "POST") return send({ id: store(request.postDataJSON(), undefined).id })
  if (request.method() === "PATCH") { Object.assign(file, request.postDataJSON()); return send({ id }) }
  if (file) return send(file.content)
  return send({ files: files.filter((f) => !f.trashed).map(({ id, properties, content }) => ({ id, properties, ...(content ? { md5Checksum: md5(content) } : {}) })) })
}

const google = `window.google = { accounts: { oauth2: {
  initTokenClient: (o) => ({ requestAccessToken: () => setTimeout(() => o.callback({ access_token: "good", expires_in: 3600 })) }),
  hasGrantedAllScopes: () => true } } }`

const server = await preview({ preview: { port: 4179, strictPort: true }, logLevel: "error" })
const browser = await chromium.launch({ channel: "chrome" })
const problems = []
try {
  const page = await browser.newPage({ viewport: { width: 1200, height: 800 } })
  page.setDefaultTimeout(10_000)
  page.on("pageerror", (e) => problems.push(e.message))
  page.on("console", (m) => { if (m.type() === "error" && !/401/.test(m.text())) problems.push(m.text()) })
  page.on("dialog", (d) => d.accept())
  await page.route("https://www.googleapis.com/**", drive)
  await page.route("https://accounts.google.com/**", (route) => route.fulfill({ contentType: "text/javascript", body: google }))
  const shot = (name) => shots && page.screenshot({ path: `${shots}/${name}.png` })
  const status = page.getByRole("status")
  const piece = () => JSON.parse(byKind("/piece.json")[0].content)

  await page.clock.install()
  await page.goto("http://localhost:4179")
  await page.getByRole("link", { name: "Privacy policy" }).click()
  await page.getByRole("heading", { name: "Privacy policy" }).waitFor()
  await shot("privacy")
  await page.goBack()
  await page.getByRole("button", { name: "Connect Google Drive" }).waitFor()
  await shot("welcome")
  await page.getByRole("button", { name: "Connect Google Drive" }).click()
  await page.getByText("Your library is empty").waitFor()

  // Adding a score, and filling in its details
  await page.locator("input[type=file]").setInputFiles(pdf)
  const dialog = page.getByRole("dialog")
  await dialog.waitFor()
  await dialog.getByLabel("Title").fill("Partita No. 2")
  await dialog.getByLabel("Composer").fill("Bach")
  const tagBox = dialog.getByLabel("Add a tag")
  await tagBox.fill("solo,")
  await tagBox.fill("recital")
  await tagBox.press("Enter")
  for (const [name, at] of [["Allemande 1", 1], [undefined, 3]]) {
    await dialog.getByRole("button", { name: "Add bookmark" }).click()
    if (name) await dialog.getByLabel("Bookmark name").last().fill(name)
    await dialog.locator(".bookmark input[type=number]").last().fill(String(at))
  }
  await shot("edit")
  await dialog.getByRole("button", { name: "Save" }).click()
  await page.getByRole("button", { name: "Open Partita No. 2" }).waitFor()
  const saved = piece()
  assert.equal(saved.composer, "Bach")
  assert.deepEqual(saved.tags, ["solo", "recital"])
  assert.deepEqual(saved.bookmarks.map((b) => [b.title, b.page]), [["Allemande 1", 0], ["Allemande 2", 2]])
  assert.equal(saved.pdf.sha256, createHash("sha256").update(readFileSync(pdf)).digest("hex"))
  assert.equal(md5(live(`pdfs/${saved.pdf.sha256}.pdf`)[0].content), md5(readFileSync(pdf)))
  assert.equal(files.filter((f) => f.mimeType?.endsWith("folder")).length, 2)

  // The same file again changes nothing
  await page.locator("input[type=file]").setInputFiles(pdf)
  await page.getByText("is already in your library").waitFor()
  assert.equal(byKind("/piece.json").length, 1)
  await page.getByRole("button", { name: "Dismiss" }).click()

  // A tablet adds markings and a field this version doesn't know
  const setId = "11111111-1111-4111-8111-111111111111"
  const wave = Array.from({ length: 40 }, (_, i) => [0.2 + i * 0.012, 0.3 + Math.sin(i / 4) * 0.03, 0.2 + i / 60, i * 8]).flat()
  store({ properties: { path: `pieces/${saved.id}/markings/${setId}.json` } }, Buffer.from(JSON.stringify({
    format: 1, id: setId, pieceId: saved.id, name: "Lesson", createdAt: 1, updatedAt: 1, pages: { 0: [
      { id: "a", tool: "pen", color: "#d32f2f", width: 0.006, points: wave },
      { id: "b", tool: "highlighter", color: "#ffeb3b", width: 0.022, points: [0.2, 0.45, 1, 0, 0.7, 0.45, 1, 90] },
    ] },
  })))
  byKind("/piece.json")[0].content = Buffer.from(JSON.stringify({ ...saved, fromTheFuture: { keep: true } }))
  await page.getByRole("button", { name: /Sync now/ }).click()
  await status.getByText("Refreshing").waitFor({ state: "detached" })

  // Viewing
  await page.getByRole("button", { name: "Open Partita No. 2" }).click()
  await page.getByLabel("Markings").waitFor()
  await page.waitForFunction(() => {
    const dark = (canvas) => { const d = canvas.getContext("2d").getImageData(0, 0, canvas.width, canvas.height).data; let n = 0; for (let i = 0; i < d.length; i += 4) if (d[i + 3] > 0 && d[i] + d[i + 1] + d[i + 2] < 600) n++; return n }
    const [score, ink] = document.querySelectorAll(".page canvas")
    return score && ink && dark(score) > 1000 && dark(ink) > 300
  })
  await shot("viewer")
  await page.getByRole("navigation").getByText("Allemande 2").click()
  await page.waitForFunction(() => Math.abs(document.querySelector('[aria-label="Page 3"]').getBoundingClientRect().top - document.querySelector(".viewer main").getBoundingClientRect().top) < 40)
  await page.getByRole("button", { name: "← Library" }).click()

  // Search and tags
  await page.getByLabel("Search").fill("allemande 2")
  await page.getByRole("button", { name: "Open Partita No. 2" }).waitFor()
  await page.getByLabel("Search").fill("nothing like it")
  await page.getByText("No matches").waitFor()
  await page.getByLabel("Search").fill("")
  await shot("library")

  // Editing tags: suggestions, Enter, keyboard and mouse ordering, removing
  await page.getByRole("button", { name: "Edit tags for Partita No. 2" }).click()
  await dialog.getByRole("button", { name: "Remove solo" }).click()
  await tagBox.pressSequentially("so")
  await dialog.getByRole("option", { name: "solo", exact: true, selected: true }).waitFor()
  await shot("tags")
  await tagBox.press("Enter")
  await tagBox.pressSequentially("Baroque")
  await tagBox.press("Enter")
  const tokens = () => dialog.locator(".token").evaluateAll((all) => all.map((t) => t.firstChild.textContent))
  assert.deepEqual(await tokens(), ["recital", "solo", "Baroque"])
  await dialog.getByRole("button", { name: "Remove Baroque" }).press("ArrowLeft")
  assert.deepEqual(await tokens(), ["recital", "Baroque", "solo"])
  await dialog.locator(".token", { hasText: "solo" }).dragTo(dialog.locator(".token", { hasText: "recital" }), { targetPosition: { x: 4, y: 10 } })
  assert.deepEqual(await tokens(), ["solo", "recital", "Baroque"])
  await tagBox.press("Enter")
  await dialog.waitFor({ state: "detached" })
  await page.getByRole("button", { name: "Baroque", exact: true }).waitFor()
  assert.deepEqual(piece().tags, ["solo", "recital", "Baroque"])

  // Pinning: only existing tags, saved in one file, shown first
  await page.getByRole("button", { name: "Choose pinned tags" }).click()
  const pinBox = dialog.getByLabel("Find a tag to pin")
  await pinBox.fill("no such tag")
  await pinBox.press("Enter")
  assert.deepEqual(await tokens(), [])
  await pinBox.fill("so")
  await pinBox.press("Enter")
  await dialog.getByRole("option", { name: "recital" }).click()
  await dialog.getByRole("button", { name: "Done" }).click()
  await page.locator(".tags .pin").nth(2).waitFor()
  assert.deepEqual(await page.locator(".tags .tag").allTextContents(), ["solo", "recital", "Baroque", "Choose pinned tags"])
  assert.deepEqual(JSON.parse(live("tags.json")[0].content).pinned, ["solo", "recital"])
  await page.getByRole("button", { name: "Choose pinned tags" }).click()
  await dialog.getByRole("button", { name: "Remove recital" }).click()
  await shot("pins")
  await page.keyboard.press("Escape")
  await page.locator(".tags .pin").nth(2).waitFor({ state: "detached" })
  assert.equal(live("tags.json").length, 1)
  assert.deepEqual(JSON.parse(live("tags.json")[0].content).pinned, ["solo"])
  await shot("pinned")

  // A change made on a tablet shows up by itself
  byKind("/piece.json")[0].content = Buffer.from(JSON.stringify({ ...piece(), composer: "J. S. Bach", updatedAt: Date.now() }))
  await page.clock.fastForward(16_000)
  await page.getByText("J. S. Bach").waitFor()
  await page.getByText("Synced just now").waitFor()

  // A session that runs out is picked up again
  expired = true
  await page.getByRole("button", { name: /Sync now/ }).click()
  await page.getByRole("button", { name: "Reconnect" }).waitFor()
  expired = false
  await page.getByRole("button", { name: "Reconnect" }).click()
  await page.getByRole("button", { name: "Reconnect" }).waitFor({ state: "detached" })

  // Splitting shares the PDF; deleting one piece keeps it, deleting both doesn't
  await page.getByRole("button", { name: "Split" }).click()
  await dialog.getByLabel("Title").fill("Gigue")
  await dialog.getByLabel("First page").fill("3")
  await dialog.getByText("1 more on pages outside this piece").waitFor()
  assert.equal(await dialog.locator(".bookmark input[type=number]").inputValue(), "1")
  await dialog.getByRole("button", { name: "Save" }).click()
  await page.getByRole("button", { name: "Open Gigue" }).waitFor()
  for (const [title, pdfsLeft] of [["Partita No. 2", 1], ["Gigue", 0]]) {
    await page.locator("li", { hasText: title }).getByRole("button", { name: "Delete" }).click()
    await page.locator("li", { hasText: title }).waitFor({ state: "detached" })
    await page.getByRole("button", { name: /^Trash/ }).click()
    await page.locator("li", { hasText: title }).getByRole("button", { name: "Delete forever" }).click()
    await page.getByText("Trash is empty").waitFor()
    await page.getByRole("button", { name: /^Trash/ }).click()
    assert.equal(byKind("pdfs/").length, pdfsLeft, `PDFs left after deleting ${title}`)
  }
  assert.equal(byKind("/markings/").length, 0)
  const records = byKind("/piece.json").map((f) => JSON.parse(f.content))
  assert.ok(records.length === 2 && records.every((r) => r.purged))
  assert.deepEqual(records.find((r) => r.id === saved.id).fromTheFuture, { keep: true })

  // Something that isn't a PDF
  await page.locator("input[type=file]").setInputFiles({ name: "fake.pdf", mimeType: "application/pdf", buffer: Buffer.from("nope") })
  await page.getByText("isn't a PDF that can be opened").waitFor()
  assert.deepEqual(problems, [])
  console.log(`Browser test passed (${basename(pdf)})`)
} catch (error) {
  if (shots) await browser.contexts()[0]?.pages()[0]?.screenshot({ path: `${shots}/failure.png` })
  if (problems.length) console.error("In the page:", problems)
  throw error
} finally {
  await browser.close()
  await server.close()
}
