// Runs the compiled Kotest bundle in a real browser and translates its TeamCity service
// messages into a pass/fail verdict.
//
// Deliberately NOT Vitest: Kotest 6's JS engine owns test registration and reporting itself,
// so a second framework would only wrap N Kotest tests in 1 opaque Vitest test and discard the
// TeamCity stream. Playwright supplies the browser and the console; that is the actual gap.

import { chromium } from 'playwright'
import { createServer, preview } from 'vite'
import { readFileSync, writeFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { isSettled, problemsFor } from './settle.mjs'
import { pressRequestedKeys } from './real-keys.mjs'
import { recordCspViolations, readCspViolations } from './csp-violations.mjs'

// The number of tests the suite is known to contain. A run that finds fewer has not "passed" —
// it has failed to discover something, which is the exact way this class of lane lies: the
// Kotlin/Native lane once ran 28 of 82 tests and reported green. The Gradle lanes carry
// discovered-test-count floors for this reason; so does this one.
//
// Raise it when specs are added. Lowering it needs a reason.
//
// The server-free lane (`pnpm test` / :app:webApp:webKotest) and the server-backed lane
// (`pnpm test:auth`) compile the same bundle; the second additionally enables the eight specs
// that need a live server. Two lanes, two exact floors — that is what keeps "this lane skips
// some specs" from decaying into "this lane silently stopped running them".
//
// Both floors live in `kotest-baseline.json`, keyed by lane, and are counted against
// `testStarted` — so a spec that quietly becomes server-gated trips the floor the same as one
// that stops compiling. A hand-edited constant here once sat at 211 while the suite grew to 820;
// the committed file moves only under KOTEST_UPDATE_BASELINE=1 (see the end of this script), so
// the diff lands in review next to the specs that caused it. A run that has outgrown the baseline
// by more than 10% fails too, which is what forces that diff to land with the specs.
const BASELINE_PATH = resolve(dirname(fileURLToPath(import.meta.url)), 'kotest-baseline.json')
const baseline = JSON.parse(readFileSync(BASELINE_PATH, 'utf8'))
const LANE = process.env.LU_SERVER_URL ? 'serverBacked' : 'serverFree'
// The env override stays for ad-hoc runs; the committed baseline is what CI compares
// against, so growth cannot silently re-open the gap the way a hand-edited constant did.
const MIN_TESTS = Number(process.env.KOTEST_MIN_TESTS ?? baseline[LANE])

// Kotest's JS engine emits no "run finished" marker — `mainWrapper()` calls a suspend `main` with
// an empty continuation, so there is no promise to await either. Completion is therefore inferred
// from quiescence plus nothing in flight; `settle.mjs` holds that rule and the tests for it.
// CEILING_MS only bounds a hang, and hitting it is a failure, not a result. It bounds the whole
// run, not one test, so it has to sit well clear of the suite's length: at 180 s the server-backed
// lane (~155 s on a good runner, ~210 s on a slow one) timed out mid-test and reported whichever
// test was running as hung.
const IDLE_MS = 3_000
const CEILING_MS = 600_000

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..')

// `external` points the suite at a server we did not start — used to run the very same specs
// against Ktor serving the built assets, which is the only way to prove the production path
// end to end. Vite serving dist/ and Ktor serving dist/ are different servers with different
// header and content-type behaviour; only one of them ships.
const arg = process.argv[2]
const mode = arg === 'preview' || arg === 'dev' ? arg : arg ? 'external' : 'dev'

// `root` is pinned rather than left to default: Vite resolves it from process.cwd(), so a
// runner invoked from anywhere but the project directory silently serves the wrong tree and
// 404s — which this harness would otherwise report as a zero-test run.
const server =
  mode === 'preview'
    ? await preview({ root, preview: { port: 0 } })
    : mode === 'dev'
      ? await createServer({ root, server: { port: 0 } }).then((s) => s.listen())
      : null
const BASE = server ? server.resolvedUrls.local[0].replace(/\/$/, '') : arg.replace(/\/$/, '')
console.log(`mode: ${mode}  base: ${BASE}`)

// --autoplay-policy: a headless browser has no user gestures, so Chrome's default policy
// rejects every unmuted element.play() with NotAllowedError. That would leave the whole
// Playing / advance / release / error surface of HtmlAudioPlayer unreachable by any spec.
// This is the only place the flag is set — there is one browser lane, so nothing can
// disagree with it about which paths are reachable.
const browser = await chromium.launch({
  args: ['--autoplay-policy=no-user-gesture-required'],
})
const page = await browser.newPage()

const started = []
const failed = []
const finished = []
const ignored = []
const pageErrors = []
let lastMessageAt = Date.now()

// TeamCity service messages look like: ##teamcity[testFailed name='x' message='y']
const parse = (text) => {
  const m = /##teamcity\[(\w+)\s(.*)\]$/.exec(text.trim())
  if (!m) return
  const [, kind, rest] = m
  lastMessageAt = Date.now()
  const name = /name='((?:[^'|]|\|.)*)'/.exec(rest)?.[1] ?? '(unnamed)'
  if (kind === 'testStarted') started.push(name)
  else if (kind === 'testFailed') failed.push({ name, detail: rest })
  else if (kind === 'testFinished') finished.push(name)
  else if (kind === 'testIgnored') ignored.push(name)
}

page.on('console', (m) => parse(m.text()))
pressRequestedKeys(page, (error) => pageErrors.push(error))
page.on('pageerror', (e) => {
  pageErrors.push(String(e))
  lastMessageAt = Date.now()
})

// RpcTransportTest's guard, not the URL it dials: the spec builds its own RPC URL from the
// page's own origin (production topology — see the spec's KDoc), but a run under plain `pnpm
// test` (no server) must fail loudly as "no server was booted" rather than looking like a
// broken socket. `pnpm test:auth` (scripts/with-server.mjs) is the only caller that sets
// LU_SERVER_URL; a plain `pnpm test` leaves it unset and the guard trips on purpose.
await page.addInitScript((url) => {
  window.__LU_SERVER_URL = url
}, process.env.LU_SERVER_URL ?? null)

// The directory `LibrarySetupProbe` registers through the real addFolder RPC. Null under a plain
// `pnpm test`, which is what disables that spec there — the same guard shape LU_SERVER_URL uses.
await page.addInitScript((dir) => {
  window.__LU_SPARE_FOLDER = dir
}, process.env.LU_SPARE_FOLDER ?? null)

// Under `preview` the suite runs beneath the production policy, so a block there is a failure.
await recordCspViolations(page)

const startedAt = Date.now()
await page.goto(`${BASE}/test/kotest.html`, { waitUntil: 'load' })

/** The four tallies the verdict is derived from, as of right now. */
const counts = () => ({
  started: started.length,
  finished: finished.length,
  ignored: ignored.length,
  failed: failed.length,
})

let timedOut = false
for (;;) {
  await page.waitForTimeout(250)
  const now = Date.now()
  if (isSettled(counts(), { now, lastMessageAt, idleMs: IDLE_MS })) break
  if (now - startedAt > CEILING_MS) {
    timedOut = true
    break
  }
}

pageErrors.push(...(await readCspViolations(page)))

await browser.close()
await server?.close()

console.log(`started:  ${started.length}`)
console.log(`finished: ${finished.length}`)
console.log(`ignored:  ${ignored.length}`)
console.log(`failed:   ${failed.length}`)
// TeamCity escapes: |n newline, |' quote, || pipe, |[ |] brackets.
const unescape = (s) => s.replace(/\|n/g, '\n').replace(/\|(['|[\]])/g, '$1')
// A hung test is otherwise anonymous: the verdict says one started and never reported, not which.
const unreported = [...started]
for (const name of finished) {
  const at = unreported.indexOf(name)
  if (at >= 0) unreported.splice(at, 1)
}
for (const name of unreported) console.log(`  HUNG    ${unescape(name)}`)
for (const f of failed) {
  console.log(`  FAILED  ${f.name}`)
  for (const attr of ['message', 'details']) {
    const value = new RegExp(`${attr}='((?:[^'|]|\\|.)*)'`).exec(f.detail)?.[1]
    if (value) console.log(unescape(value).split('\n').map((l) => `          ${l}`).join('\n'))
  }
}
if (pageErrors.length) {
  console.log('page errors:')
  for (const e of pageErrors) console.log(`  ${e}`)
}

const problems = problemsFor({
  counts: counts(),
  timedOut,
  minTests: MIN_TESTS,
  ceilingMs: CEILING_MS,
  pageErrors,
  // An update run exists to re-record a stale baseline, so staleness must not block it.
  maxGrowth: process.env.KOTEST_UPDATE_BASELINE === '1' ? Infinity : undefined,
})

for (const p of problems) console.log(`PROBLEM: ${p}`)
console.log(problems.length === 0 ? 'RESULT: PASS' : 'RESULT: FAIL')

// Growing the suite is normal; silently shrinking the guard is not. The baseline moves
// only when someone asks for it, and the diff lands in review with the specs that caused it.
if (process.env.KOTEST_UPDATE_BASELINE === '1' && problems.length === 0) {
  baseline[LANE] = started.length
  writeFileSync(BASELINE_PATH, `${JSON.stringify(baseline, null, 2)}\n`)
  console.log(`baseline: ${LANE} = ${started.length} (updated)`)
}

process.exit(problems.length === 0 ? 0 : 1)
