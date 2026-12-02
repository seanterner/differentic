import { expect, test } from '../support/fixtures'
import { reviewDocument, shapes } from '../support/reviewDocuments'
import type { BlockPart, CompareResponse, ComparisonPage, DiffSegment, PageSection } from '../../frontend/src/api'

type Segment = Omit<Extract<DiffSegment, { type: 'SUPPRESSED' }>, 'index'>
  | Omit<Exclude<DiffSegment, { type: 'SUPPRESSED' }>, 'index'>
type Block = Omit<BlockPart, 'segments' | 'partIndex' | 'lastPart'> & { segments: Segment[] }
type Section = Omit<PageSection, 'items' | 'label' | 'continuedAfter' | 'continuedBefore'> & { heading?: Block; blocks: Block[] }

// Reassemble strictly in wire order. A page boundary can fall inside either side of a suppressed segment.
function appendPage(sections: Section[], page: ComparisonPage) {
  for (const { items, label, continuedAfter, continuedBefore, ...metadata } of page.sections) {
    let section = sections.at(-1)
    if (!continuedBefore) {
      section = { ...metadata, blocks: [] }
      sections.push(section)
    }
    if (!section || section.id !== metadata.id) throw new Error('Unexpected section continuation')
    for (const { segments, partIndex, lastPart, ...blockMetadata } of items) {
      let block = blockMetadata.kind === 'HEADING' ? section.heading : section.blocks.at(-1)
      if (partIndex === 0) {
        block = { ...blockMetadata, segments: [] }
        if (block.kind === 'HEADING') section.heading = block
        else section.blocks.push(block)
      }
      if (!block || block.id !== blockMetadata.id) throw new Error('Unexpected block continuation')
      for (const { index, ...fragment } of segments) {
        const segment = block.segments[index]
        if (!segment) {
          expect(index).toBe(block.segments.length)
          block.segments.push(fragment)
        } else if (fragment.type === 'SUPPRESSED' && segment.type === 'SUPPRESSED') {
          expect(fragment.ignored).toEqual(segment.ignored)
          segment.originalText += fragment.originalText
          segment.revisedText += fragment.revisedText
        } else if (fragment.type !== 'SUPPRESSED' && segment.type === fragment.type) {
          segment.text += fragment.text
        } else {
          throw new Error('Segment type changed across parts')
        }
      }
    }
  }
}

for (const shape of shapes) {
  test('reassembled pages match the full ' + shape + ' fixture', async ({ request, server }) => {
    async function upload(revised: boolean) {
      const response = await request.post(server.url + 'upload', {
        multipart: { file: { name: revised ? 'revised.md' : 'original.md', mimeType: 'text/markdown',
          buffer: reviewDocument(shape, revised) } },
      })
      expect(response.ok()).toBe(true)
      return (await response.json()).fileId as string
    }

    const data = { oldFileId: await upload(false), newFileId: await upload(true) }
    const fullResponse = await request.post(server.url + 'compare', { data })
    expect(fullResponse.ok()).toBe(true)
    const full = await fullResponse.json()
    const init = await request.post(server.url + 'comparisons', { data })
    expect(init.ok()).toBe(true)
    const result: CompareResponse = await init.json()
    const url = server.url + 'comparisons/' + result.comparisonId + '/pages'
    const sections: Section[] = []
    let cursor: string | null = null
    for (let position = 1; position <= result.page.totalPages; position++) {
      const response = await request.get(url, { params: cursor ? { cursor } : {} })
      expect(response.ok()).toBe(true)
      const bytes = await response.body()
      expect(bytes.length).toBeLessThanOrEqual(128 * 1024)
      const page: ComparisonPage = JSON.parse(bytes.toString())
      expect(page.position).toBe(position)
      expect(page.totalPages).toBe(result.page.totalPages)
      expect(page.sections.reduce((n, s) => n + Math.max(1, s.items.length), 0)).toBeLessThanOrEqual(100)
      if (position === result.page.position) expect(page).toEqual(result.page)
      appendPage(sections, page)
      cursor = page.nextCursor
      expect(cursor !== null).toBe(position < page.totalPages)
    }
    expect(sections).toEqual(full.sections)
  })
}
