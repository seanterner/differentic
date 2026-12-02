// Shared Playwright fixtures: a packaged server per test, an API recorder, and helpers that drive
// the workspace through its real controls.

import { test as base, expect, type Page } from '@playwright/test'
import { join } from 'node:path'
import { recordApi, type ApiRecorder } from './network'
import { REPO_ROOT, startServer, type ServerHandle } from './server'

/** Upload fixtures shared with the backend integration tests. */
export const DOCUMENTS = join(REPO_ROOT, 'backend', 'src', 'test', 'resources', 'fixtures', 'documents')

export function documentPath(name: string): string {
  return join(DOCUMENTS, name)
}

export type Side = 'original' | 'revised'

export class Workspace {
  constructor(readonly page: Page) {}

  /** Selects a file through the side's hidden file input and waits for its upload to finish. */
  async select(side: Side, fileName: string): Promise<void> {
    await this.page.locator(`input[type=file][data-side=${side}]`).setInputFiles(documentPath(fileName))
    await expect(this.page.getByTestId(`${side}-name`)).toHaveText(fileName)
    await expect(this.fileStatus(side)).toHaveText(/\bsections?\b/)
  }

  fileStatus(side: Side) {
    return this.page.getByTestId(`${side}-name`).locator('xpath=following-sibling::span[1]')
  }

  /** Sets an Ignore toggle by its visible label, such as `Heading & list numbering`. */
  async setIgnore(label: string, on: boolean): Promise<void> {
    await this.setToggle(label, on)
  }

  async setAlgorithm(label: 'Myers' | 'LCS'): Promise<void> {
    await this.page.locator('label.segment', { hasText: label }).click()
    await expect(this.page.getByRole('radio', { name: label, exact: true })).toBeChecked()
  }

  async setChangesOnly(on: boolean): Promise<void> {
    await this.setToggle('Changes only', on)
  }

  async setShowIgnored(on: boolean): Promise<void> {
    await this.setToggle('Show ignored differences', on)
  }

  /** Clicks a toggle's visible label, as a user does; its checkbox sits under the drawn track. */
  private async setToggle(label: string, on: boolean): Promise<void> {
    const input = this.page.getByLabel(label, { exact: true })
    if ((await input.isChecked()) !== on) await this.page.locator('label.toggle', { hasText: label }).click()
    await expect(input).toBeChecked({ checked: on })
  }

  /**
   * Presses Compare, waits for the first /compare response, then for the workspace to leave its busy
   * state, which also covers any automatic recovery uploads and retry.
   */
  async compare(): Promise<void> {
    const responded = this.page.waitForResponse((response) => new URL(response.url()).pathname === '/compare')
    await this.page.getByRole('button', { name: 'Compare', exact: true }).click()
    await responded
    await expect(this.page.locator('.file-row button.btn-primary')).toHaveText('Compare')
  }

  summary() {
    return this.page.getByTestId('summary')
  }

  section(unifiedId: string) {
    return this.page.locator(`section.doc-section[data-section-id="${unifiedId}"]`)
  }
}

export const test = base.extend<{ server: ServerHandle; api: ApiRecorder; workspace: Workspace }>({
  server: async ({}, use) => {
    const server = await startServer()
    try {
      await use(server)
    } finally {
      await server.stop()
    }
  },
  api: async ({ page, server }, use) => {
    await use(recordApi(page, server.url))
  },
  workspace: async ({ page, server }, use) => {
    await page.goto(server.url)
    await use(new Workspace(page))
  },
})

export { expect }
