// W6: expiry recovery re-uploads only the unavailable inputs, into one session, and retries once with
// the failed request's settings. Covers a real server restart, live-session single and dual expiry,
// settings changes with valid IDs, failed recovery, an unsuccessful retry, and a superseded run.

import type { Page } from '@playwright/test'
import { expect, test, type Workspace } from '../support/fixtures'
import { sessionId, type ApiCall, type ApiRecorder } from '../support/network'

const ORIGINAL = 'parenthesized-prose-original.md'
const REVISED = 'parenthesized-prose-revised.md'

/** Idle timeout for the live-session expiry tests; the session itself lasts 30 minutes. */
const IDLE_TIMEOUT_MS = 8_000

interface CompareBody {
  oldFileId: string
  newFileId: string
  algorithm: string
  ignore: Record<string, boolean>
}

interface CompareResult extends CompareBody {
  comparisonId: string
}

interface UploadResult {
  fileId: string
  fileName: string
}

interface Problem {
  status: number
  code: string
  detail: string
  unavailable?: string[]
}

const NON_DEFAULT = { whitespace: false, case: true, punctuation: false, numbering: true }

function body(call: ApiCall): CompareBody {
  return call.body as CompareBody
}

function uploaded(call: ApiCall): UploadResult {
  return call.responseBody as UploadResult
}

/** Lets any stray automatic request start and finish before counting requests. */
async function quiet(page: Page, api: ApiRecorder): Promise<void> {
  await page.waitForTimeout(1_500)
  await api.settled()
}

/** The second upload was dispatched only after the first one's response arrived. */
function expectSequential(first: ApiCall, second: ApiCall): void {
  expect(first.respondedSeq).toBeDefined()
  expect(second.sentSeq).toBeGreaterThan(first.respondedSeq!)
}

/** Selects both fixtures, applies LCS with Case and Numbering Ignore, and loads a result. */
async function loadNonDefaultResult(workspace: Workspace, api: ApiRecorder): Promise<CompareResult> {
  await workspace.select('original', ORIGINAL)
  await workspace.select('revised', REVISED)
  await workspace.setAlgorithm('Longest Sequence')
  await workspace.setIgnore('Case', true)
  await workspace.setIgnore('Heading & list numbering', true)
  await workspace.compare()
  await api.settled()
  expect(api.uploads()).toHaveLength(2)
  expect(api.compares()).toHaveLength(1)
  const [first] = api.compares()
  expect(first.status).toBe(200)
  expect(body(first)).toMatchObject({ algorithm: 'LCS', ignore: NON_DEFAULT })
  const result = first.responseBody as CompareResult
  await expect(workspace.summary()).toBeVisible()
  expect(await workspace.shownComparisonId()).toBe(result.comparisonId)
  return result
}

test.describe('after a real server restart', () => {
  test('both inputs recover into one new session and one retry keeps the original settings', async ({ page, api, server, workspace }) => {
    const before = await loadNonDefaultResult(workspace, api)
    const staleSession = sessionId(api.uploads()[0].cookie ?? api.uploads()[0].setCookie)
    expect(staleSession).toBeDefined()

    // New process on the same origin; the page keeps its selections, IDs, and stale cookie.
    await server.restart()
    expect(server.generation).toBe(2)
    const mark = api.calls.length
    await workspace.compare()
    await quiet(page, api)
    const calls = api.calls.slice(mark)
    const compares = calls.filter((call) => call.path === '/comparisons')
    const uploads = calls.filter((call) => call.path === '/upload')
    expect(calls.map((call) => call.path)).toEqual(['/comparisons', '/upload', '/upload', '/comparisons'])

    // The initial request names both inputs unavailable.
    const [failed, retry] = compares
    expect(failed.status).toBe(404)
    expect(sessionId(failed.cookie)).toBe(staleSession)
    expect(body(failed)).toEqual({ oldFileId: before.oldFileId, newFileId: before.newFileId, algorithm: 'LCS', ignore: NON_DEFAULT })
    const problem = failed.responseBody as Problem
    expect(problem.code).toBe('FILE_UNAVAILABLE')
    expect([...(problem.unavailable ?? [])].sort()).toEqual(['newFileId', 'oldFileId'])

    // Two replacement uploads: the first establishes a new session, the second joins it.
    const [first, second] = uploads
    expect(uploads.map((call) => call.status)).toEqual([200, 200])
    expect(uploads.map((call) => uploaded(call).fileName)).toEqual([ORIGINAL, REVISED])
    expect(sessionId(first.cookie)).toBe(staleSession)
    const newSession = sessionId(first.setCookie)
    expect(newSession).toBeDefined()
    expect(newSession).not.toBe(staleSession)
    expectSequential(first, second)
    expect(sessionId(second.cookie)).toBe(newSession)
    expect(sessionId(second.setCookie)).toBeUndefined()

    // Exactly one retry, in the new session, with both replacements and the failed request's settings.
    const replacements = { oldFileId: uploaded(first).fileId, newFileId: uploaded(second).fileId }
    expect(replacements.oldFileId).not.toBe(before.oldFileId)
    expect(replacements.newFileId).not.toBe(before.newFileId)
    expect(retry.status).toBe(200)
    expect(sessionId(retry.cookie)).toBe(newSession)
    expect(sessionId(retry.setCookie)).toBeUndefined()
    expect(body(retry)).toEqual({ ...replacements, algorithm: 'LCS', ignore: NON_DEFAULT })
    const after = retry.responseBody as CompareResult
    expect(after).toMatchObject({ ...replacements, algorithm: 'LCS', ignore: NON_DEFAULT })

    // The new result renders without a recovery error.
    expect(await workspace.shownComparisonId()).toBe(after.comparisonId)
    await expect(workspace.errorBanner()).toHaveCount(0)
    await expect(workspace.fileStatus('original')).toHaveText(/\bsections?\b/)
    await expect(workspace.fileStatus('revised')).toHaveText(/\bsections?\b/)
    await expect(page.locator('.result del').first()).toContainText('API')
    await expect(page.locator('.result ins').first()).toContainText('RFC')
  })

  test('a failed replacement upload stops recovery without a retry', async ({ page, api, server, workspace }) => {
    await loadNonDefaultResult(workspace, api)
    await server.restart()

    // The first replacement upload meets a stopped server: a real connection failure.
    await page.route('**/upload', async (route) => {
      await server.stop()
      await route.continue()
    }, { times: 1 })
    const mark = api.calls.length
    await workspace.compare()
    await quiet(page, api)
    const calls = api.calls.slice(mark)
    expect(calls.map((call) => [call.path, call.status])).toEqual([['/comparisons', 404], ['/upload', undefined]])
    await expect(workspace.fileStatus('original')).toHaveText(' / The server could not be reached.')
    await expect(workspace.errorBanner()).toHaveCount(0)

    // A new action after the server returns uploads both selections into one session and compares.
    await server.restart()
    const retryMark = api.calls.length
    await workspace.compare()
    await quiet(page, api)
    const next = api.calls.slice(retryMark)
    expect(next.map((call) => [call.path, call.status])).toEqual([['/upload', 200], ['/upload', 200], ['/comparisons', 200]])
    expectSequential(next[0], next[1])
    const session = sessionId(next[0].setCookie)
    expect(session).toBeDefined()
    expect(sessionId(next[1].cookie)).toBe(session)
    expect(sessionId(next[2].cookie)).toBe(session)
    expect(body(next[2])).toEqual({ oldFileId: uploaded(next[0]).fileId, newFileId: uploaded(next[1]).fileId, algorithm: 'LCS', ignore: NON_DEFAULT })
    expect(await workspace.shownComparisonId()).toBe((next[2].responseBody as CompareResult).comparisonId)
  })

  test('an unsuccessful retry is shown and not retried again', async ({ page, api, server, workspace }) => {
    const before = await loadNonDefaultResult(workspace, api)
    await server.restart()

    // Hold the automatic retry while the server restarts again, so it really finds no session.
    let compares = 0
    await page.route('**/comparisons', async (route) => {
      if (++compares === 2) await server.restart()
      await route.continue()
    })
    const mark = api.calls.length
    await workspace.compare()
    await quiet(page, api)
    const calls = api.calls.slice(mark)
    expect(calls.map((call) => [call.path, call.status])).toEqual([['/comparisons', 404], ['/upload', 200], ['/upload', 200], ['/comparisons', 404]])
    const retry = calls[3]
    expect(body(retry)).toEqual({ oldFileId: uploaded(calls[1]).fileId, newFileId: uploaded(calls[2]).fileId, algorithm: 'LCS', ignore: NON_DEFAULT })
    const problem = retry.responseBody as Problem
    expect(problem.code).toBe('FILE_UNAVAILABLE')
    await expect(workspace.errorBanner()).toHaveText(problem.detail)
    // Nothing new is rendered: the result loaded before the restart stays as it was.
    expect(await workspace.shownComparisonId()).toBe(before.comparisonId)
  })

  test('a superseded recovery neither retries nor renders; the latest run reuses its uploads', async ({ page, api, server, workspace }) => {
    await loadNonDefaultResult(workspace, api)
    await server.restart()

    // Hold the first replacement upload until a settings change has started a newer run.
    let release!: () => void
    const released = new Promise<void>((done) => (release = done))
    let held!: () => void
    const holding = new Promise<void>((done) => (held = done))
    await page.route('**/upload', async (route) => {
      held()
      await released
      await route.continue()
    }, { times: 1 })

    const mark = api.calls.length
    await workspace.compareButton().click()
    await holding
    await workspace.setIgnore('Whitespace', true)
    await workspace.applyButton().click()
    release()
    await expect.poll(() => api.compares().length - 1).toBe(2)
    await workspace.idle()
    await quiet(page, api)

    const calls = api.calls.slice(mark)
    expect(calls.map((call) => [call.path, call.status])).toEqual([['/comparisons', 404], ['/upload', 200], ['/upload', 200], ['/comparisons', 200]])
    const [failed, first, second, latest] = calls
    expect(body(failed)).toMatchObject({ algorithm: 'LCS', ignore: NON_DEFAULT })
    expectSequential(first, second)
    const session = sessionId(first.setCookie)
    expect(sessionId(second.cookie)).toBe(session)
    expect(sessionId(latest.cookie)).toBe(session)
    // Only the newer run compares, with its own settings; the superseded run sends no retry.
    expect(body(latest)).toEqual({
      oldFileId: uploaded(first).fileId,
      newFileId: uploaded(second).fileId,
      algorithm: 'LCS',
      ignore: { ...NON_DEFAULT, whitespace: true },
    })
    expect(await workspace.shownComparisonId()).toBe((latest.responseBody as CompareResult).comparisonId)
    await expect(workspace.errorBanner()).toHaveCount(0)
  })
})

test.describe('in a live session', () => {
  test.use({ serverArgs: [`--differentic.upload.cache.idle-timeout=${IDLE_TIMEOUT_MS / 1000}s`] })

  test('a single expired input is re-uploaded and the other ID is reused', async ({ page, api, workspace }) => {
    // Stagger the uploads so only the revised entry passes the idle timeout.
    await workspace.select('revised', REVISED)
    await page.waitForTimeout(IDLE_TIMEOUT_MS * 0.6)
    await workspace.select('original', ORIGINAL)
    await workspace.setAlgorithm('Longest Sequence')
    await workspace.setIgnore('Punctuation', true)
    await page.waitForTimeout(IDLE_TIMEOUT_MS * 0.6)
    await api.settled()
    const [revisedUpload, originalUpload] = api.uploads()
    const session = sessionId(revisedUpload.setCookie)
    expect(session).toBeDefined()

    const mark = api.calls.length
    await workspace.compare()
    await quiet(page, api)
    const calls = api.calls.slice(mark)
    expect(calls.map((call) => [call.path, call.status])).toEqual([['/comparisons', 404], ['/upload', 200], ['/comparisons', 200]])
    const [failed, replacement, retry] = calls
    const settings = { algorithm: 'LCS', ignore: { whitespace: false, case: false, punctuation: true, numbering: false } }
    expect(body(failed)).toEqual({ oldFileId: uploaded(originalUpload).fileId, newFileId: uploaded(revisedUpload).fileId, ...settings })
    expect((failed.responseBody as Problem).unavailable).toEqual(['newFileId'])
    expect(uploaded(replacement).fileName).toBe(REVISED)
    expect(sessionId(replacement.cookie)).toBe(session)
    expect(replacement.setCookie).toBeUndefined()
    expect(body(retry)).toEqual({ oldFileId: uploaded(originalUpload).fileId, newFileId: uploaded(replacement).fileId, ...settings })
    expect(await workspace.shownComparisonId()).toBe((retry.responseBody as CompareResult).comparisonId)
    await expect(workspace.errorBanner()).toHaveCount(0)
  })

  test('settings changes reuse valid IDs, and dual expiry re-uploads both into the same session', async ({ page, api, workspace }) => {
    await workspace.select('original', ORIGINAL)
    await workspace.select('revised', REVISED)
    await workspace.compare()
    await api.settled()
    const [originalUpload, revisedUpload] = api.uploads()
    const session = sessionId(originalUpload.setCookie)
    expect(session).toBeDefined()
    expect(sessionId(revisedUpload.cookie)).toBe(session)
    const ids = { oldFileId: uploaded(originalUpload).fileId, newFileId: uploaded(revisedUpload).fileId }

    // A settings change with both IDs valid posts the existing IDs and uploads nothing.
    let mark = api.calls.length
    await workspace.setAlgorithm('Longest Sequence')
    await workspace.apply()
    await quiet(page, api)
    let calls = api.calls.slice(mark)
    expect(calls.map((call) => [call.path, call.status])).toEqual([['/comparisons', 200]])
    expect(body(calls[0])).toEqual({ ...ids, algorithm: 'LCS', ignore: { whitespace: false, case: false, punctuation: false, numbering: false } })

    // Both entries pass the idle timeout while the session stays valid; the next change recovers both.
    await page.waitForTimeout(IDLE_TIMEOUT_MS + 1_500)
    mark = api.calls.length
    await workspace.setIgnore('Whitespace', true)
    await workspace.apply()
    await quiet(page, api)
    calls = api.calls.slice(mark)
    expect(calls.map((call) => [call.path, call.status])).toEqual([['/comparisons', 404], ['/upload', 200], ['/upload', 200], ['/comparisons', 200]])
    const [failed, first, second, retry] = calls
    const settings = { algorithm: 'LCS', ignore: { whitespace: true, case: false, punctuation: false, numbering: false } }
    expect(body(failed)).toEqual({ ...ids, ...settings })
    expect([...((failed.responseBody as Problem).unavailable ?? [])].sort()).toEqual(['newFileId', 'oldFileId'])
    expectSequential(first, second)
    for (const call of [failed, first, second, retry]) {
      expect(sessionId(call.cookie)).toBe(session)
      expect(call.setCookie).toBeUndefined()
    }
    const replacements = { oldFileId: uploaded(first).fileId, newFileId: uploaded(second).fileId }
    expect(replacements.oldFileId).not.toBe(ids.oldFileId)
    expect(replacements.newFileId).not.toBe(ids.newFileId)
    expect(body(retry)).toEqual({ ...replacements, ...settings })
    expect(await workspace.shownComparisonId()).toBe((retry.responseBody as CompareResult).comparisonId)
    await expect(workspace.errorBanner()).toHaveCount(0)

    // The replacements are retained: the next settings change reuses them without uploading.
    mark = api.calls.length
    await workspace.setAlgorithm('Shortest Sequence')
    await workspace.apply()
    await quiet(page, api)
    calls = api.calls.slice(mark)
    expect(calls.map((call) => [call.path, call.status])).toEqual([['/comparisons', 200]])
    expect(body(calls[0])).toEqual({ ...replacements, algorithm: 'MYERS', ignore: settings.ignore })
  })
})
