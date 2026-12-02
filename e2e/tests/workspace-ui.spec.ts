// Refreshed workspace UI: the file row's icon buttons, labels, and one-line upload status; the Diff
// Grouping and Ignore settings with their hint; the disabled Compare; the light-only theme; and the
// result area's placeholder and busy state.
// Every test requests the `workspace` fixture, which opens the page, even when it only uses `page`.

import type { Page } from '@playwright/test'
import { expect, test, type Side, type Workspace } from '../support/fixtures'

const ORIGINAL = 'parenthesized-prose-original.md'
const REVISED = 'parenthesized-prose-revised.md'

const IGNORE_TOGGLES = ['Whitespace', 'Case', 'Punctuation', 'Heading & list numbering']

const SETTINGS_HINT = 'Compare uses the selected settings. Click Apply to update the result after changing settings.'

/** Light palette from index.css, as computed colours. */
const LIGHT = {
  pageBackground: 'rgb(248, 249, 253)',
  text: 'rgb(29, 34, 48)',
  surface: 'rgb(255, 255, 255)',
  addedBackground: 'rgb(220, 245, 220)',
  addedText: 'rgb(23, 80, 31)',
  removedBackground: 'rgb(253, 226, 223)',
  removedText: 'rgb(122, 31, 23)',
}

const BUTTONS: Record<Side, { name: string; label: string }> = {
  original: { name: 'Select File 1 (original)', label: 'File 1:' },
  revised: { name: 'Select File 2 (revised)', label: 'File 2:' },
}

/** Selects an in-memory Markdown document through the side's hidden file input. */
async function selectText(page: Page, side: Side, name: string, text: string): Promise<void> {
  await page
    .locator(`input[type=file][data-side=${side}]`)
    .setInputFiles({ name, mimeType: 'text/markdown', buffer: Buffer.from(text, 'utf8') })
}

function picker(page: Page, side: Side) {
  return page.locator('.file-picker').filter({ has: page.locator(`input[type=file][data-side=${side}]`) })
}

function fileLine(page: Page, side: Side) {
  return picker(page, side).locator('.file-info')
}

/**
 * Holds the next request to `path` until the returned release function is called, then passes it to
 * the server, or answers it with `failure` when given. Later requests are not held.
 */
async function holdNext(page: Page, path: '/upload' | '/comparisons', failure?: { status: number; body: object }): Promise<() => void> {
  let release!: () => void
  const gate = new Promise<void>((done) => (release = done))
  await page.route(
    (url) => url.pathname === path,
    async (route) => {
      await gate
      if (failure) {
        await route.fulfill({ status: failure.status, contentType: 'application/problem+json', body: JSON.stringify(failure.body) })
      } else {
        await route.continue()
      }
    },
    { times: 1 },
  )
  return release
}

async function holdUploads(page: Page): Promise<() => void> {
  return holdNext(page, '/upload')
}

test.describe('file row', () => {
  test('readiness reflects file selections', async ({ page, workspace }) => {
    await expect(workspace.compareButton()).toBeDisabled()

    await workspace.select('original', ORIGINAL)
    await expect(page.getByTestId('original-name')).toHaveText(ORIGINAL)
    await expect(workspace.compareButton()).toBeDisabled()

    await workspace.select('revised', REVISED)
    await expect(page.getByTestId('revised-name')).toHaveText(REVISED)
    await expect(workspace.compareButton()).toBeEnabled()
  })

  test('file buttons are labelled folder icons', async ({ page, workspace }) => {
    await expect(workspace.compareButton()).toBeDisabled()
    for (const side of ['original', 'revised'] as const) {
      const { name, label } = BUTTONS[side]
      const button = page.getByRole('button', { name, exact: true })
      await expect(button).toBeVisible()
      await expect(button).toHaveAttribute('title', name)
      // The button shows only its folder icon, which is decorative and loaded.
      await expect(button).toHaveText('')
      const icon = button.locator('img')
      await expect(icon).toHaveAttribute('alt', '')
      await expect(icon).toBeVisible()
      expect(await icon.evaluate((img: HTMLImageElement) => img.complete && img.naturalWidth > 0)).toBe(true)
      // The visible label sits beside the button, inside the same picker.
      const visibleLabel = picker(page, side).locator('.file-label')
      await expect(visibleLabel).toHaveText(label)
      await expect(visibleLabel).toHaveCSS('font-weight', '700')
      await expect(fileLine(page, side)).toHaveText('No file selected')
    }
    // The old text labels are gone.
    await expect(page.getByRole('button', { name: /Select (original|revised) file/ })).toHaveCount(0)
  })
})

test.describe('upload status shares the filename line', () => {
  test('uploading, then the section count', async ({ page, workspace }) => {
    const release = await holdUploads(page)
    await selectText(page, 'original', 'two.md', '# Alpha\n\nFirst.\n\n# Beta\n\nSecond.\n')
    const line = fileLine(page, 'original')
    await expect(line).toHaveText('two.md / Uploading…')
    await expect(line.locator('.file-warning')).toHaveCount(0)

    release()
    await expect(line).toHaveText('two.md / 2 sections')
    await expect(line.locator('.file-warning')).toHaveCount(0)
    await expect(line.locator('.file-error')).toHaveCount(0)
  })

  test('one section reads in the singular', async ({ page, workspace }) => {
    await selectText(page, 'revised', 'one.md', '# Only\n\nJust one section.\n')
    await expect(fileLine(page, 'revised')).toHaveText('one.md / 1 section')
  })

  test('warnings follow the count, truncated with the full text as a tooltip', async ({ page, workspace }) => {
    await selectText(page, 'original', 'empty-heading.md', '# Intro\n\nText.\n\n#\n\nA body under an empty heading.\n')
    const line = fileLine(page, 'original')
    await expect(line).toHaveText('empty-heading.md / 2 sections · empty heading')
    const warning = line.locator('.file-warning')
    await expect(warning).toHaveText(' · empty heading')
    await expect(warning).toHaveAttribute('title', 'empty heading')

    // A long warning list on a narrow window is cut off with an ellipsis, and its tooltip keeps it all.
    await page.setViewportSize({ width: 520, height: 800 })
    await selectText(page, 'original', 'many-warnings.md', '# Empty section\n\n#\n\nA body under an empty heading.\n')
    await expect(line).toHaveText('many-warnings.md / 2 sections · empty section, empty heading')
    await expect(warning).toHaveAttribute('title', 'empty section, empty heading')
    await expect(warning).toHaveCSS('text-overflow', 'ellipsis')
    expect(await warning.evaluate((element) => element.scrollWidth > element.clientWidth)).toBe(true)
  })

  test('a rejected upload shows its error with no count', async ({ page, workspace }) => {
    await selectText(page, 'revised', 'empty.md', '')
    const line = fileLine(page, 'revised')
    const error = line.locator('.file-error')
    await expect(error).toHaveText(/^ \/ \S/)
    const message = ((await error.textContent()) ?? '').slice(' / '.length)
    await expect(error).toHaveAttribute('title', message)
    await expect(line).toHaveText(`empty.md / ${message}`)
    await expect(line).not.toContainText(/\bsections?\b/)
    await expect(line.locator('.file-warning')).toHaveCount(0)
  })
})

test.describe('settings', () => {
  test('the initial view exposes the agreed defaults', async ({ page, workspace }) => {
    const grouping = page.getByRole('radiogroup', { name: 'Diff Grouping', exact: true })
    await expect(grouping).toBeVisible()
    await expect(grouping.getByRole('radio')).toHaveCount(2)
    await expect(grouping.getByRole('radio', { name: 'Shortest Sequence', exact: true })).toBeChecked()
    await expect(grouping.getByRole('radio', { name: 'Longest Sequence', exact: true })).not.toBeChecked()
    for (const label of IGNORE_TOGGLES) {
      await expect(page.getByLabel(label, { exact: true })).not.toBeChecked()
    }
    await expect(workspace.applyButton()).toBeDisabled()
    // The selector sits above the result area.
    const groupingBox = await grouping.boundingBox()
    const resultBox = await page.locator('.result').boundingBox()
    expect(groupingBox!.y + groupingBox!.height).toBeLessThanOrEqual(resultBox!.y)
  })

  test('Diff Grouping options map to the word algorithms', async ({ api, workspace }) => {
    await workspace.select('original', ORIGINAL)
    await workspace.select('revised', REVISED)
    await workspace.compare()
    await workspace.setAlgorithm('Longest Sequence')
    await workspace.apply()
    await api.settled()
    const compares = api.compares()
    expect(compares.map((call) => (call.body as { algorithm: string }).algorithm)).toEqual(['MYERS', 'LCS'])
    expect(compares.every((call) => call.status === 200)).toBe(true)
  })

  test('the settings explain Compare and Apply', async ({ page, workspace }) => {
    const hint = page.locator('#comparison-settings-hint')
    await expect(hint).toHaveText(SETTINGS_HINT)
    const settings = page.getByRole('region', { name: 'Comparison settings', exact: true })
    await expect(settings).toHaveAttribute('aria-describedby', 'comparison-settings-hint')
    await expect(settings).toHaveAccessibleDescription(SETTINGS_HINT)
    // The hint follows the settings controls.
    const hintBox = await hint.boundingBox()
    const groupingBox = await page.getByRole('radiogroup', { name: 'Diff Grouping' }).boundingBox()
    expect(hintBox!.y).toBeGreaterThanOrEqual(groupingBox!.y + groupingBox!.height)
  })
})

test('a disabled Compare stays legible', async ({ workspace }) => {
  const compare = workspace.compareButton()
  await expect(compare).toBeDisabled()
  await expect(compare).toHaveCSS('opacity', '1')
  await expect(compare).toHaveCSS('color', 'rgb(83, 71, 47)')
  const disabledBackground = await compare.evaluate((element) => getComputedStyle(element).backgroundImage)
  expect(disabledBackground).toContain('rgb(250, 246, 231)')

  await workspace.select('original', ORIGINAL)
  await workspace.select('revised', REVISED)
  await expect(compare).toBeEnabled()
  const enabledBackground = await compare.evaluate((element) => getComputedStyle(element).backgroundImage)
  expect(enabledBackground).toContain('rgb(255, 227, 113)')
  expect(enabledBackground).not.toBe(disabledBackground)
})

/** Computed theme colours of the page, a control, the document surface, and the diff markers. */
async function themeColours(page: Page) {
  return page.evaluate(() => {
    const style = (selector: string) => getComputedStyle(document.querySelector(selector)!)
    const body = style('body')
    const added = style('.document ins.seg-added:not(.seg-ign)')
    const removed = style('.document del.seg-removed:not(.seg-ign)')
    return {
      colorScheme: style('html').colorScheme,
      pageBackground: body.backgroundColor,
      text: body.color,
      control: style('.file-row .btn').backgroundImage,
      surface: style('.document').backgroundColor,
      addedBackground: added.backgroundColor,
      addedText: added.color,
      removedBackground: removed.backgroundColor,
      removedText: removed.color,
    }
  })
}

async function loadWordChange(page: Page, workspace: Workspace): Promise<void> {
  await selectText(page, 'original', 'fox-original.md', '# Fox\n\nThe quick brown fox jumps.\n')
  await selectText(page, 'revised', 'fox-revised.md', '# Fox\n\nThe slow brown fox jumps.\n')
  await expect(fileLine(page, 'revised')).toHaveText('fox-revised.md / 1 section')
  await workspace.compare()
  await expect(page.locator('.document ins.seg-added')).toHaveText('slow')
  await expect(page.locator('.document del.seg-removed')).toHaveText('quick')
}

test.describe('under a dark colour-scheme preference', () => {
  test.use({ colorScheme: 'dark' })

  test('the workspace keeps the light theme', async ({ page, workspace }) => {
    expect(await page.evaluate(() => matchMedia('(prefers-color-scheme: dark)').matches)).toBe(true)
    await loadWordChange(page, workspace)

    const dark = await themeColours(page)
    expect(dark).toMatchObject({ colorScheme: 'light', ...LIGHT })
    expect(dark.control).toContain('rgb(255, 255, 255)')

    // Nothing differs from the same page under a light preference.
    await page.emulateMedia({ colorScheme: 'light' })
    expect(await page.evaluate(() => matchMedia('(prefers-color-scheme: dark)').matches)).toBe(false)
    expect(await themeColours(page)).toEqual(dark)
  })
})

test.describe('result area status', () => {
  const PLACEHOLDER = '.result .document-placeholder'

  test('the placeholder follows the workspace state', async ({ page, workspace }) => {
    const placeholder = page.locator(PLACEHOLDER)
    await expect(placeholder).toHaveText('Select two files to compare.')
    await workspace.select('original', ORIGINAL)
    await expect(placeholder).toHaveText('Select two files to compare.')
    await workspace.select('revised', REVISED)
    await expect(placeholder).toHaveText('Press Compare to see the differences.')

    const release = await holdNext(page, '/comparisons')
    await workspace.compareButton().click()
    await expect(placeholder).toHaveText('Comparing files…')
    release()
    await expect(workspace.summary()).toBeVisible()
    await expect(placeholder).toHaveCount(0)
  })

  test('the busy state is announced with and without an earlier result', async ({ page, workspace }) => {
    const result = page.locator('.result')
    await expect(result).toHaveAttribute('aria-busy', 'false')
    await workspace.select('original', ORIGINAL)
    await workspace.select('revised', REVISED)
    await expect(result).toHaveAttribute('aria-busy', 'false')

    // First comparison: no result on screen yet.
    let release = await holdNext(page, '/comparisons')
    await workspace.compareButton().click()
    await expect(result).toHaveAttribute('aria-busy', 'true')
    await expect(page.locator(PLACEHOLDER)).toHaveText('Comparing files…')
    release()
    await workspace.idle()
    await expect(result).toHaveAttribute('aria-busy', 'false')
    const first = await workspace.shownComparisonId()
    expect(first).toBeTruthy()

    // Apply keeps the earlier result on screen while the area is marked busy.
    release = await holdNext(page, '/comparisons')
    await workspace.setIgnore('Case', true)
    await workspace.applyButton().click()
    await expect(result).toHaveAttribute('aria-busy', 'true')
    await expect(workspace.summary()).toBeVisible()
    expect(await workspace.shownComparisonId()).toBe(first)
    release()
    await workspace.idle()
    await expect(result).toHaveAttribute('aria-busy', 'false')
    expect(await workspace.shownComparisonId()).not.toBe(first)
  })

  test('the busy state clears after a failed comparison', async ({ page, workspace }) => {
    const result = page.locator('.result')
    await workspace.select('original', ORIGINAL)
    await workspace.select('revised', REVISED)

    const release = await holdNext(page, '/comparisons', {
      status: 500,
      body: { status: 500, code: 'COMPARISON_FAILED', title: 'Comparison failed', detail: 'The comparison failed.' },
    })
    await workspace.compareButton().click()
    await expect(result).toHaveAttribute('aria-busy', 'true')
    await expect(page.locator(PLACEHOLDER)).toHaveText('Comparing files…')
    release()
    await expect(workspace.errorBanner()).toContainText('The comparison failed.')
    await workspace.idle()
    await expect(result).toHaveAttribute('aria-busy', 'false')
    await expect(page.locator(PLACEHOLDER)).toHaveText('Press Compare to see the differences.')
  })
})
