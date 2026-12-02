import type { Page, Route } from '@playwright/test'
import type { BlockPart, ComparisonPage, CompareRequest, CompareResponse, DiffSegment } from '../../frontend/src/api'
import { expect, test, type Workspace } from '../support/fixtures'

const ORIGINAL = 'parenthesized-prose-original.md'
const REVISED = 'parenthesized-prose-revised.md'
const SUMMARY = { modified: 1, added: 2, removed: 3, moved: 4, ignored: 1, coarsened: 1 }
const PAGE_ROUTE = '**/comparisons/*/pages?*'

function block(id: string, text: string): BlockPart {
  return { id, kind: 'PARAGRAPH', change: 'UNCHANGED', partIndex: 0, lastPart: true, coarsened: false, segments: [{ index: 0, type: 'EQUAL', text }] }
}

function changedBlock(id: string, prefix: string): BlockPart {
  const segments: DiffSegment[] = [
    { index: 0, type: 'EQUAL', text: prefix },
    { index: 1, type: 'REMOVED', text: 'previous outcome' },
    { index: 2, type: 'ADDED', text: 'new outcome' },
  ]
  return { ...block(id, ''), change: 'MODIFIED', segments }
}

function reviewPage(position: number, items: BlockPart[], totalPages = 3): ComparisonPage {
  return {
    position, totalPages,
    previousCursor: position > 1 ? `page-${position - 1}` : null,
    nextCursor: position < totalPages ? `page-${position + 1}` : null,
    sections: [{
      id: 'u1', change: 'MODIFIED', moved: false, diffMode: 'WORD', label: 'Review notes',
      originalLevel: 1, revisedLevel: 1, continuedBefore: position > 1, continuedAfter: position < totalPages, items,
    }],
  }
}

function envelope(route: Route, comparisonId: string, page: ComparisonPage, firstChange: CompareResponse['firstChange'] = null) {
  const request = route.request().postDataJSON() as CompareRequest
  const result: CompareResponse = { ...request, comparisonId, page, summary: SUMMARY, firstChange }
  return route.fulfill({ json: result })
}

async function selectPair(workspace: Workspace) {
  await workspace.select('original', ORIGINAL)
  await workspace.select('revised', REVISED)
}

function measures(page: Page) {
  return page.evaluate(() => performance.getEntriesByName('differentic.review', 'measure').map((entry) => entry.duration))
}

function cursor(route: Route): string | null {
  return new URL(route.request().url()).searchParams.get('cursor')
}

test('the first inline highlight is in view, pages are cached, and local controls keep a bounded window', async ({ page, workspace }) => {
  const tall = changedBlock('u1.edit', 'Unchanged line of the same paragraph.\n'.repeat(100))
  const unchanged = Array.from({ length: 89 }, (_, index) => block(
    `u1.b${index}`, `Paragraph ${index}.` + '\nMore context for this paragraph.'.repeat(index % 4),
  ))
  unchanged[80].segments = [{ index: 0, type: 'SUPPRESSED', originalText: 'ALPHA', revisedText: 'Alpha', ignored: ['CASE'] }]
  const first = reviewPage(1, [{ ...block('u1.heading', 'Review notes'), kind: 'HEADING' }, block('u1.intro', 'Opening paragraph.')])
  const second = reviewPage(2, [...unchanged, { ...tall, coarsened: true, lastPart: false }])
  const third = reviewPage(3, [{ ...block(tall.id, 'Continued paragraph. '), change: 'MODIFIED', partIndex: 1 }, block('u1.end', 'Closing paragraph.')])
  await page.route('**/comparisons', (route) => envelope(route, 'review', second, { sectionId: 'u1', blockId: tall.id, partIndex: 0 }))
  const pageReads: (string | null)[] = []
  await page.route(PAGE_ROUTE, (route) => {
    const token = cursor(route)
    pageReads.push(token)
    return route.fulfill({ json: token === 'page-1' ? first : third })
  })

  await selectPair(workspace)
  await workspace.compare()
  const result = page.getByRole('article', { name: 'Comparison result' })
  const controls = page.getByRole('group', { name: 'Comparison pages' })
  const previous = controls.getByRole('button', { name: 'Previous page' })
  const next = controls.getByRole('button', { name: 'Next page' })
  const position = controls.getByRole('status')
  const blocks = result.locator('[data-block-id]')
  const summary = '1 modified · 2 added · 3 removed · 4 moved · 1 ignored difference · 1 block with coarse detail'
  await expect(position).toHaveText('Page 2 of 3')
  await expect(workspace.summary()).toHaveText(summary)
  await expect(result.locator('ins')).toHaveText('new outcome')
  await expect(result.locator('ins')).toBeInViewport()
  expect(await blocks.count()).toBeLessThan(35)
  expect(await measures(page)).toHaveLength(1)
  await expect.poll(() => pageReads).toEqual(['page-3'])

  await previous.click()
  await expect(position).toHaveText('Page 1 of 3')
  await expect(result.getByText('Opening paragraph.')).toBeInViewport()
  await expect(previous).toBeFocused()
  await page.keyboard.press('Tab')
  await expect(next).toBeFocused()
  await page.keyboard.press('Enter')
  await expect(position).toHaveText('Page 2 of 3')
  await expect(result.getByText('Review notes · continued')).toBeInViewport()
  await expect(result.getByText(/^Paragraph 0\./)).toBeInViewport()
  await next.click()
  await expect(position).toHaveText('Page 3 of 3')
  await expect(result.locator(`[data-block-id="${tall.id}"][data-part-index="1"]`)).toHaveText('Continued paragraph.')
  await expect(workspace.summary()).toHaveText(summary)
  await expect(next).toBeFocused()
  await previous.click()
  await expect(position).toHaveText('Page 2 of 3')
  expect(pageReads).toEqual(['page-3', 'page-1'])

  await workspace.setChangesOnly(true)
  await workspace.setShowIgnored(true)
  await expect(result.locator('.seg-ignored-shown del')).toHaveText('ALPHA')
  await expect(result.locator('.seg-ignored-shown ins')).toHaveText('Alpha')
  await workspace.setShowIgnored(false)
  const collapsed = result.getByRole('button', { name: /Unchanged.*paragraphs.*Show/ })
  await collapsed.first().focus()
  await result.evaluate((element) => element.scrollTop = element.scrollHeight)
  await expect(result).toBeFocused()
  await result.evaluate((element) => element.scrollTop = 0)
  await collapsed.first().focus()
  await collapsed.first().press('Enter')
  await expect(result).toBeFocused()
  await expect(result.getByText(/^Paragraph 0\./)).toBeInViewport()
  expect(await blocks.count()).toBeLessThan(35)
  await result.evaluate((element) => element.scrollTop = element.scrollHeight)
  await expect(result.locator('ins')).toHaveText('new outcome')
  await expect(result.locator('ins')).toBeInViewport()
  expect(await blocks.count()).toBeLessThan(35)
  await workspace.setChangesOnly(false)
  await result.evaluate((element) => element.scrollTop = 0)
  await expect(result.getByText(/^Paragraph 0\./)).toBeInViewport()
  await expect(position).toHaveText('Page 2 of 3')
  await expect(workspace.summary()).toHaveText(summary)
  expect(pageReads).toEqual(['page-3', 'page-1'])
  expect(await measures(page)).toHaveLength(1)

  // A retained POST can return the same handle. It still positions and measures a new review.
  await workspace.compare()
  await expect(result.locator('ins')).toBeInViewport()
  expect(await workspace.shownComparisonId()).toBe('review')
  expect(await measures(page)).toHaveLength(2)
})

test('paging keeps the old page while loading, offers a retry, and explains how to rebuild an expired result', async ({ page, api, workspace }) => {
  const first = reviewPage(1, [block('p1', 'First page content.')])
  const second = reviewPage(2, [block('p2', 'Second page content.')])
  let comparison = 0
  await page.route('**/comparisons', (route) => envelope(route, `result-${++comparison}`, first))
  let release!: () => void
  const held = new Promise<void>((resolve) => { release = resolve })
  let attempts = 0
  await page.route(PAGE_ROUTE, async (route) => {
    if (cursor(route) === 'page-3') {
      await route.fulfill({ status: 404, json: { status: 404, code: 'RESULT_UNAVAILABLE', detail: 'No result available.' } })
    } else if (++attempts === 1) {
      await held
      await route.fulfill({ status: 500, json: { status: 500, code: 'PAGE_FAILED', detail: 'Temporary failure.' } })
    } else {
      await route.fulfill({ json: second })
    }
  })

  await selectPair(workspace)
  await workspace.compare()
  const result = page.locator('.result')
  const next = page.getByRole('button', { name: 'Next page' })
  await next.click()
  await expect(result).toHaveAttribute('aria-busy', 'true')
  await expect(result.getByText('First page content.')).toBeVisible()
  release()
  await expect(workspace.errorBanner()).toHaveText('Could not load the page. Temporary failure.')
  await expect(result).toHaveAttribute('aria-busy', 'false')
  await expect(result.getByText('First page content.')).toBeVisible()
  await page.getByRole('button', { name: 'Retry page' }).click()
  await expect(result.getByText('Second page content.')).toBeVisible()
  await next.click()
  await expect(workspace.errorBanner()).toHaveText(/Click Compare to rebuild it using the selected files/)
  await expect(result.getByText('Second page content.')).toBeVisible()
  await expect(page.getByRole('button', { name: 'Retry page' })).toHaveCount(0)
  await expect(next).toBeDisabled()
  await workspace.compare()
  await expect(result.getByText('First page content.')).toBeVisible()
  await expect(workspace.errorBanner()).toHaveCount(0)
  await api.settled()
  expect(api.uploads()).toHaveLength(2)
  expect(api.compares().map((call) => call.body)).toEqual([api.compares()[0].body, api.compares()[0].body])
})

for (const supersede of ['applied settings', 'a new file'] as const) {
  test(`a page response cannot replace the review after ${supersede}`, async ({ page, workspace }) => {
    let comparisons = 0
    const initial = reviewPage(1, [block('p1', 'Existing page.')], 2)
    const updated = reviewPage(1, [block('p1', 'Updated page.')], 1)
    await page.route('**/comparisons', (route) => envelope(route, `review-${++comparisons}`, comparisons === 1 ? initial : updated))
    let release!: () => void
    const held = new Promise<void>((resolve) => { release = resolve })
    await page.route(PAGE_ROUTE, async (route) => {
      await held
      await route.fulfill({ json: reviewPage(2, [block('p2', 'Stale page.')], 2) }).catch(() => undefined)
    })
    await selectPair(workspace)
    await workspace.compare()
    await page.getByRole('button', { name: 'Next page' }).click()
    await expect(page.locator('.result')).toHaveAttribute('aria-busy', 'true')
    if (supersede === 'applied settings') {
      await workspace.setIgnore('Case', true)
      await workspace.apply()
    } else {
      await workspace.select('revised', 'heading-level-revised.md')
      await expect(page.getByText('Press Compare to see the differences.')).toBeVisible()
      await workspace.compare()
    }
    release()
    await expect(page.getByText('Updated page.')).toBeVisible()
    await expect(page.getByText('Stale page.')).toHaveCount(0)
    await expect(workspace.errorBanner()).toHaveCount(0)
    expect(await workspace.shownComparisonId()).toBe('review-2')
  })
}

test.describe('fallback for comparisons without visible changes', () => {
  test.use({ serverArgs: ['--differentic.paging.max-items=3'] })

  for (const suppressed of [false, true]) {
    test(`${suppressed ? 'suppressed-only' : 'identical'} results open page one and record review time`, async ({ page, workspace }) => {
      const paragraphs = Array.from({ length: 8 }, (_, index) => `Sample paragraph ${index}.`)
      const original = `# Review notes\n\n${paragraphs.join('\n\n')}`
      const revised = suppressed ? original.replace('Sample paragraph 7.', 'SAMPLE paragraph 7.') : original
      for (const [side, content] of [['original', original], ['revised', revised]] as const) {
        await page.locator(`input[data-side=${side}]`).setInputFiles({ name: `${side}.md`, mimeType: 'text/markdown', buffer: Buffer.from(content) })
      }
      if (suppressed) await workspace.setIgnore('Case', true)
      await workspace.compare()
      await expect(page.getByRole('group', { name: 'Comparison pages' }).getByRole('status')).toHaveText('Page 1 of 3')
      await expect(page.getByText('Sample paragraph 0.')).toBeInViewport()
      await expect(workspace.summary()).toContainText(suppressed ? '1 ignored difference' : '0 ignored differences')
      const [duration] = await measures(page)
      expect(duration).toBeGreaterThan(0)
    })
  }
})
