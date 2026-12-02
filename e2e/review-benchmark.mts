// One packaged JVM and headless Chromium per invocation. See docs/large-file-review-performance.md.
import { chromium } from '@playwright/test'
import type { ReviewAnchor } from '../frontend/src/api.ts'
import { readFileSync, mkdtempSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { reviewDocument, shapes } from './support/reviewDocuments.ts'
import { startServer } from './support/server.ts'

if (!['full', 'paged'].includes(process.argv[2])) throw new Error('Choose full or paged')
const paged = process.argv[2] === 'paged'
const route = paged ? '/comparisons' : '/compare'
const samples = Number(process.env.SAMPLES ?? 5)
const traceDir = mkdtempSync(join(tmpdir(), 'differentic-benchmark-'))
const server = await startServer({
  traceDir,
  args: [
    '--server.tomcat.accesslog.enabled=true',
    '--server.tomcat.accesslog.directory=' + traceDir,
    '--server.tomcat.accesslog.prefix=benchmark',
    '--server.tomcat.accesslog.suffix=.log',
    '--server.tomcat.accesslog.file-date-format=',
    '--server.tomcat.accesslog.buffered=false',
    '--server.tomcat.accesslog.pattern=%U %{ms}T',
  ],
})
console.error('Server access log and trace:', traceDir)
const browser = await chromium.launch().catch(async error => {
  await server.stop()
  throw error
})
try {
  for (const shape of shapes) {
    const original = reviewDocument(shape, false)
    const revised = reviewDocument(shape, true)
    for (let sample = 0; sample < samples; sample++) {
      const context = await browser.newContext({ viewport: { width: 1280, height: 800 } })
      const page = await context.newPage()
      await page.goto(server.url)
      for (const [side, buffer] of [['original', original], ['revised', revised]] as const) {
        const uploaded = page.waitForResponse(r => r.url().endsWith('/upload'))
        await page.locator('input[data-side=' + side + ']').setInputFiles({ name: side + '.md', mimeType: 'text/markdown', buffer })
        const upload = await uploaded
        if (!upload.ok()) throw new Error('Upload failed for ' + shape + ': ' + await upload.text())
      }
      for (const cache of ['cold', 'repeat']) {
        const received = page.waitForResponse(r => new URL(r.url()).pathname === route, { timeout: 120_000 })
        const rendered = page.evaluate(async ({ route, paged }) => {
          performance.clearResourceTimings()
          performance.clearMeasures()
          const start = performance.now()
          const button = [...document.querySelectorAll('button')].find(b => b.textContent === 'Compare')!
          button.click()
          await new Promise<void>((resolve, reject) => {
            const deadline = performance.now() + 120_000
            function check() {
              const alert = document.querySelector('[role="alert"]')
              if (alert) return reject(new Error(alert.textContent ?? 'Workspace reported a failure'))
              const resource = performance.getEntriesByName(location.origin + route).at(-1)
              const ready = document.querySelector('.result[data-comparison-id][aria-busy="false"]')
              const review = performance.getEntriesByName('differentic.review', 'measure').at(-1)
              if (resource && ready && (!paged || review)) requestAnimationFrame(() => resolve())
              else if (performance.now() > deadline) reject(new Error('Review timed out'))
              else requestAnimationFrame(check)
            }
            requestAnimationFrame(check)
          })
          const resource = performance.getEntriesByName(location.origin + route).at(-1) as PerformanceResourceTiming
          return {
            browserMs: performance.now() - start,
            reviewMs: performance.getEntriesByName('differentic.review', 'measure').at(-1)?.duration,
            jsonBytes: resource.decodedBodySize,
            encodedBytes: resource.encodedBodySize,
            transferBytes: resource.transferSize,
            mounted: document.querySelectorAll('[data-block-id]').length,
          }
        }, { route, paged })
        const [response, timing] = await Promise.all([received, rendered])
        const json = await response.json()
        if (!response.ok()) throw new Error(JSON.stringify(json))
        const anchorVisible = paged ? await page.evaluate((anchor: ReviewAnchor | null) => {
          if (!anchor) return true
          const selector = anchor.blockId === null ? '[data-section-id="' + CSS.escape(anchor.sectionId) + '"]'
            : '[data-block-id="' + CSS.escape(anchor.blockId) + '"][data-part-index="' + anchor.partIndex + '"]'
          const block = document.querySelector(selector)
          const target = block?.querySelector('[data-review-change], [data-review-badge]') ?? block
          const bounds = document.querySelector('.document')!.getBoundingClientRect()
          return [...target?.getClientRects() ?? []].some(rect =>
            rect.bottom > Math.max(0, bounds.top) && rect.top < Math.min(innerHeight, bounds.bottom))
        }, json.firstChange) : undefined
        const log = readFileSync(join(server.traceDir, 'benchmark.log'), 'utf8')
        const serverMs = Number(log.trim().split('\n').filter(l => l.startsWith(route + ' ')).at(-1)?.split(' ')[1])
        if (!Number.isFinite(serverMs) || timing.jsonBytes <= 0) throw new Error('Missing timing or response sizes')
        const sections = json.sections?.length
        const blocks = json.sections?.reduce(
          (n: number, s: { blocks: unknown[]; heading?: unknown }) => n + s.blocks.length + Number(!!s.heading), 0)
        console.log(JSON.stringify({
          shape, sample, cache, originalBytes: original.length, revisedBytes: revised.length, sections, blocks,
          pages: json.page?.totalPages, position: json.page?.position, anchorVisible, id: json.comparisonId,
          serverMs, ...timing,
        }))
        if (anchorVisible === false) throw new Error('Review timing ended with an offscreen change in ' + shape)
      }
      await context.close()
    }
  }
} finally {
  await browser.close()
  await server.stop()
}
