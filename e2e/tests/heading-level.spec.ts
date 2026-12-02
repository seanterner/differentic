// W4: an empty Markdown heading that changes from `#` to `##` above identical body text.

import { expect, test } from '../support/fixtures'

interface CompareBody {
  page: {
    sections: {
      id: string
      change: string
      originalLevel: number
      revisedLevel: number
      items: { kind: string; change: string; segments: unknown[] }[]
    }[]
  }
}

test('an empty heading level edit stays visible and counted in both review modes', async ({ page, api, workspace }) => {
  await workspace.select('original', 'heading-level-original.md')
  await workspace.select('revised', 'heading-level-revised.md')
  await workspace.setIgnore('Heading & list numbering', true)
  await workspace.compare()
  await api.settled()

  // One upload per file and one comparison with Numbering Ignore enabled.
  expect(api.uploads()).toHaveLength(2)
  expect(api.compares()).toHaveLength(1)
  const request = api.compares()[0]
  expect(request.status).toBe(200)
  expect(request.body).toMatchObject({
    algorithm: 'MYERS',
    ignore: { whitespace: false, case: false, punctuation: false, numbering: true },
  })
  const [unified] = (request.responseBody as CompareBody).page.sections
  expect(unified).toMatchObject({ change: 'MODIFIED', originalLevel: 1, revisedLevel: 2 })
  expect(unified.items[0]).toMatchObject({ kind: 'HEADING', change: 'MODIFIED', segments: [] })

  const summaryText = '1 modified · 0 added · 0 removed · 0 moved · 0 ignored differences'
  const section = workspace.section(unified.id)
  const heading = section.getByRole('heading')
  const blocks = section.locator('.doc-block')
  const document = page.getByRole('article', { name: 'Comparison result' })

  // Full document: the badge is the heading's only content, and nothing is highlighted.
  await expect(workspace.summary()).toHaveText(summaryText)
  await expect(heading).toHaveText('H1 → H2')
  await expect(heading.locator('.badge')).toHaveText('H1 → H2')
  await expect(heading).toHaveAttribute('aria-level', '2')
  await expect(blocks).toHaveCount(3)
  await expect(blocks.first()).toHaveText(/^The heading above has a marker but no text\./)
  await expect(document.locator('ins, del, .seg-ignored, .seg-ignored-gap')).toHaveCount(0)

  // Changes only: the level edit keeps its badge and the first body block as context.
  const callsBeforeToggle = api.calls.length
  await workspace.setChangesOnly(true)
  await expect(workspace.summary()).toHaveText(summaryText)
  await expect(heading).toHaveText('H1 → H2')
  await expect(blocks).toHaveCount(1)
  await expect(blocks.first()).toHaveText(/^The heading above has a marker but no text\./)
  await expect(section.locator('button.collapsed')).toHaveText(/Unchanged · 2 paragraphs/)
  await expect(document.locator('ins, del, .seg-ignored, .seg-ignored-gap')).toHaveCount(0)

  await workspace.setChangesOnly(false)
  await expect(blocks).toHaveCount(3)
  await expect(heading).toHaveText('H1 → H2')

  // Toggling the review mode works on the loaded result only.
  await page.waitForLoadState('networkidle')
  await api.settled()
  expect(api.calls.slice(callsBeforeToggle)).toEqual([])
})
