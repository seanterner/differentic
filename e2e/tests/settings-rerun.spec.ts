// Compare and Apply commit staged settings with the existing or in-flight upload IDs.

import type { Page } from '@playwright/test'
import { documentPath, expect, test, type Workspace } from '../support/fixtures'
import type { ApiCall, ApiRecorder } from '../support/network'

const ORIGINAL = 'parenthesized-prose-original.md'
const REVISED = 'parenthesized-prose-revised.md'
const OTHER_REVISED = 'heading-level-revised.md'

const NO_IGNORE = { whitespace: false, case: false, punctuation: false, numbering: false }
const IGNORE_CASE = { ...NO_IGNORE, case: true }

interface CompareBody {
  oldFileId: string
  newFileId: string
  algorithm: string
  ignore: Record<string, boolean>
}

interface UploadResult {
  fileId: string
  fileName: string
}

function body(call: ApiCall): CompareBody {
  return call.body as CompareBody
}

function uploaded(call: ApiCall): UploadResult {
  return call.responseBody as UploadResult
}

function comparisonId(call: ApiCall): string {
  return (call.responseBody as { comparisonId: string }).comparisonId
}

/** Lets any stray automatic request start and finish before counting requests. */
async function quiet(page: Page, api: ApiRecorder): Promise<void> {
  await page.waitForTimeout(1_500)
  await api.settled()
}

/** A promise the test resolves later, plus its resolver. */
function gate(): { opened: Promise<void>; open: () => void } {
  let open!: () => void
  const opened = new Promise<void>((done) => (open = done))
  return { opened, open }
}

/** Selects both fixtures and returns their upload IDs, before any comparison. */
async function selectBoth(workspace: Workspace, api: ApiRecorder): Promise<{ oldFileId: string; newFileId: string }> {
  await workspace.select('original', ORIGINAL)
  await workspace.select('revised', REVISED)
  await api.settled()
  const [original, revised] = api.uploads()
  expect(api.uploads().map((call) => [uploaded(call).fileName, call.status])).toEqual([[ORIGINAL, 200], [REVISED, 200]])
  return { oldFileId: uploaded(original).fileId, newFileId: uploaded(revised).fileId }
}

test.describe('applying settings after Compare', () => {
  test('several staged edits send one comparison with the existing IDs', async ({ page, api, workspace }) => {
    const ids = await selectBoth(workspace, api)
    await workspace.compare()
    await api.settled()
    expect(api.compares()).toHaveLength(1)
    expect(body(api.compares()[0])).toEqual({ ...ids, algorithm: 'MYERS', ignore: NO_IGNORE })
    const first = await workspace.shownComparisonId()

    const mark = api.calls.length
    await workspace.setAlgorithm('Longest Sequence')
    await workspace.setIgnore('Case', true)
    await workspace.setIgnore('Punctuation', true)
    await quiet(page, api)
    expect(api.calls.slice(mark)).toEqual([])
    expect(await workspace.shownComparisonId()).toBe(first)
    await workspace.apply()
    await api.settled()
    const calls = api.calls.slice(mark)
    expect(calls.map((call) => [call.path, call.status])).toEqual([['/comparisons', 200]])
    expect(body(calls[0])).toEqual({ ...ids, algorithm: 'LCS', ignore: { ...IGNORE_CASE, punctuation: true } })
    expect(await workspace.shownComparisonId()).toBe(comparisonId(calls[0]))
    await expect(workspace.applyButton()).toBeDisabled()
    await expect(workspace.errorBanner()).toHaveCount(0)
  })

  test('while a slow comparison is still running, compares again and shows only the newer result', async ({ page, api, workspace }) => {
    const ids = await selectBoth(workspace, api)

    // Hold an already computed response until the Apply has rendered a newer result.
    const held = gate()
    const release = gate()
    await page.route('**/comparisons', async (route) => {
      const response = await route.fetch()
      held.open()
      await release.opened
      await route.fulfill({ response }).catch(() => undefined)
    }, { times: 1 })

    let comparesSent = 0
    page.on('request', (request) => {
      if (new URL(request.url()).pathname === '/comparisons') comparesSent++
    })
    const mark = api.calls.length
    await workspace.compareButton().click()
    await held.opened
    await workspace.setIgnore('Case', true)
    await workspace.apply()
    await expect.poll(() => comparesSent).toBe(2)
    release.open()
    await expect.poll(() => api.compares().length).toBe(2)
    await quiet(page, api)

    const calls = api.calls.slice(mark)
    expect(calls.filter((call) => call.path === '/upload')).toHaveLength(0)
    expect(calls.filter((call) => call.status === 200)).toHaveLength(1)
    const bodies = calls.map(body).sort((a, b) => Number(a.ignore.case) - Number(b.ignore.case))
    expect(bodies).toEqual([
      { ...ids, algorithm: 'MYERS', ignore: NO_IGNORE },
      { ...ids, algorithm: 'MYERS', ignore: IGNORE_CASE },
    ])
    const latest = calls.find((call) => body(call).ignore.case)!
    expect(await workspace.shownComparisonId()).toBe(comparisonId(latest))
    expect(await page.evaluate(() => performance.getEntriesByName('differentic.review').length)).toBe(1)
    await expect(workspace.errorBanner()).toHaveCount(0)
  })

  test('after a failed comparison, compares again with the existing IDs and uploads nothing', async ({ page, api, workspace }) => {
    const ids = await selectBoth(workspace, api)

    // The first /comparisons never reaches the server.
    await page.route('**/comparisons', (route) => route.abort('connectionrefused'), { times: 1 })
    const mark = api.calls.length
    await workspace.compareButton().click()
    await expect(workspace.errorBanner()).toHaveText('The server could not be reached.')
    await workspace.idle()
    await api.settled()
    expect(await workspace.shownComparisonId()).toBeNull()

    expect(await page.evaluate(() => performance.getEntriesByName('differentic.review').length)).toBe(0)
    await workspace.setIgnore('Case', true)
    await workspace.apply()
    await quiet(page, api)
    const calls = api.calls.slice(mark)
    expect(calls.map((call) => [call.path, call.status])).toEqual([['/comparisons', undefined], ['/comparisons', 200]])
    expect(body(calls[0])).toEqual({ ...ids, algorithm: 'MYERS', ignore: NO_IGNORE })
    expect(body(calls[1])).toEqual({ ...ids, algorithm: 'MYERS', ignore: IGNORE_CASE })
    expect(await workspace.shownComparisonId()).toBe(comparisonId(calls[1]))
    await expect(workspace.errorBanner()).toHaveCount(0)
  })
})

test('a new selection waits for Compare before settings changes compare again', async ({ page, api, workspace }) => {
  const ids = await selectBoth(workspace, api)
  await workspace.compare()
  await api.settled()
  expect(api.compares()).toHaveLength(1)

  // Selecting a new revised file clears the result; its upload is the only request.
  let mark = api.calls.length
  await workspace.select('revised', OTHER_REVISED)
  await api.settled()
  let calls = api.calls.slice(mark)
  expect(calls.map((call) => [call.path, call.status])).toEqual([['/upload', 200]])
  const newRevisedId = uploaded(calls[0]).fileId
  expect(await workspace.shownComparisonId()).toBeNull()

  // Setting changes before Compare send nothing.
  mark = api.calls.length
  await workspace.setIgnore('Case', true)
  await workspace.setIgnore('Whitespace', true)
  await workspace.setIgnore('Whitespace', false)
  await quiet(page, api)
  expect(api.calls.slice(mark)).toEqual([])
  expect(await workspace.shownComparisonId()).toBeNull()

  // Compare sends one /comparisons with the current settings and both retained IDs.
  mark = api.calls.length
  await workspace.compare()
  await quiet(page, api)
  calls = api.calls.slice(mark)
  expect(calls.map((call) => [call.path, call.status])).toEqual([['/comparisons', 200]])
  expect(body(calls[0])).toEqual({ oldFileId: ids.oldFileId, newFileId: newRevisedId, algorithm: 'MYERS', ignore: IGNORE_CASE })
  expect(await workspace.shownComparisonId()).toBe(comparisonId(calls[0]))

  // After that Compare, the user can apply further changes.
  mark = api.calls.length
  await workspace.setIgnore('Case', false)
  await workspace.apply()
  await quiet(page, api)
  calls = api.calls.slice(mark)
  expect(calls.map((call) => [call.path, call.status])).toEqual([['/comparisons', 200]])
  expect(body(calls[0])).toEqual({ oldFileId: ids.oldFileId, newFileId: newRevisedId, algorithm: 'MYERS', ignore: NO_IGNORE })
})

test('a run superseded during its uploads sends no comparison; the latest run reuses the uploads', async ({ page, api, workspace }) => {
  // Hold every upload until both Compare and Apply have started their runs.
  const held = gate()
  const release = gate()
  await page.route('**/upload', async (route) => {
    held.open()
    await release.opened
    await route.continue()
  })

  await api.settled()
  const mark = api.calls.length
  await page.locator('input[type=file][data-side=original]').setInputFiles(documentPath(ORIGINAL))
  await page.locator('input[type=file][data-side=revised]').setInputFiles(documentPath(REVISED))
  await held.opened
  await expect(workspace.compareButton()).toBeEnabled()
  await workspace.compareButton().click()
  await workspace.setIgnore('Case', true)
  await workspace.applyButton().click()
  await quiet(page, api)
  expect(api.calls.slice(mark)).toEqual([])

  release.open()
  await expect.poll(() => api.compares().length).toBe(1)
  await workspace.idle()
  await quiet(page, api)

  // Each file is uploaded once, and only the latest run compares, with the latest settings.
  const calls = api.calls.slice(mark)
  expect(calls.map((call) => [call.path, call.status])).toEqual([['/upload', 200], ['/upload', 200], ['/comparisons', 200]])
  const [original, revised, latest] = calls
  expect([uploaded(original).fileName, uploaded(revised).fileName]).toEqual([ORIGINAL, REVISED])
  expect(body(latest)).toEqual({
    oldFileId: uploaded(original).fileId,
    newFileId: uploaded(revised).fileId,
    algorithm: 'MYERS',
    ignore: IGNORE_CASE,
  })
  expect(await workspace.shownComparisonId()).toBe(comparisonId(latest))
  await expect(workspace.summary()).toBeVisible()
  await expect(workspace.errorBanner()).toHaveCount(0)
})
