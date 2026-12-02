// Local review rules for the loaded page.

import type { BlockPart, PageSection } from './api'

export interface ReviewOptions {
  changesOnly: boolean
  showIgnored: boolean
}

export type BodyItem =
  | { kind: 'block'; block: BlockPart }
  | { kind: 'collapsed'; key: string; count: number; wholeSection: boolean }

/** Unchanged blocks kept on each side of a change in Changes only. */
export const CONTEXT_BLOCKS = 1
/** A run of unchanged blocks collapses only when it would hide at least this many. */
export const MIN_COLLAPSED_BLOCKS = 2

function hasSuppressed(block: BlockPart): boolean {
  return block.segments.some((segment) => segment.type === 'SUPPRESSED')
}

function isChangedBlock(block: BlockPart, options: ReviewOptions): boolean {
  return block.change !== 'UNCHANGED' || (options.showIgnored && hasSuppressed(block))
}

/** The body items to render for one section under the current review options. */
export function sectionBody(section: PageSection, options: ReviewOptions, expanded: ReadonlySet<string>): BodyItem[] {
  const blocks = section.items.filter((item) => item.kind === 'PARAGRAPH')
  const all = blocks.map((block): BodyItem => ({ kind: 'block', block }))
  if (!options.changesOnly || blocks.length === 0) return all

  const headingChanged = section.items.some((item) => item.kind === 'HEADING' && isChangedBlock(item, options))
  const changed = blocks.map((block) => isChangedBlock(block, options))

  if (!headingChanged && !changed.includes(true)) {
    const key = `${section.id}:all`
    return expanded.has(key) ? all : [{ kind: 'collapsed', key, count: blocks.length, wholeSection: true }]
  }

  const visible = changed.slice()
  const keepAround = (index: number) => {
    for (let offset = -CONTEXT_BLOCKS; offset <= CONTEXT_BLOCKS; offset++) {
      const target = index + offset
      if (target >= 0 && target < blocks.length) visible[target] = true
    }
  }
  changed.forEach((isChanged, index) => isChanged && keepAround(index))
  if (headingChanged) {
    for (let index = 0; index < Math.min(CONTEXT_BLOCKS, blocks.length); index++) visible[index] = true
  }

  const items: BodyItem[] = []
  let index = 0
  while (index < blocks.length) {
    if (visible[index]) {
      items.push(all[index])
      index++
      continue
    }
    const start = index
    while (index < blocks.length && !visible[index]) index++
    const key = `${section.id}:${start}`
    if (index - start >= MIN_COLLAPSED_BLOCKS && !expanded.has(key)) {
      items.push({ kind: 'collapsed', key, count: index - start, wholeSection: false })
    } else {
      items.push(...all.slice(start, index))
    }
  }
  return items
}
