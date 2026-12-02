// Local review rules. See design.md: Review view. Everything here works on the loaded result only.

import type { CompareResponse, UnifiedBlock, UnifiedSection } from './api'

export interface ReviewOptions {
  changesOnly: boolean
  showIgnored: boolean
}

export type BodyItem =
  | { kind: 'block'; block: UnifiedBlock }
  | { kind: 'collapsed'; key: string; count: number; wholeSection: boolean }

/** Unchanged blocks kept on each side of a change in Changes only. */
export const CONTEXT_BLOCKS = 1
/** A run of unchanged blocks collapses only when it would hide at least this many. */
export const MIN_COLLAPSED_BLOCKS = 2

export function hasSuppressed(block: UnifiedBlock): boolean {
  return block.segments.some((segment) => segment.type === 'SUPPRESSED')
}

export function isChangedBlock(block: UnifiedBlock, options: ReviewOptions): boolean {
  return block.change !== 'UNCHANGED' || (options.showIgnored && hasSuppressed(block))
}

/** The body items to render for one section under the current review options. */
export function sectionBody(section: UnifiedSection, options: ReviewOptions, expanded: ReadonlySet<string>): BodyItem[] {
  const blocks = section.blocks
  const all = blocks.map((block): BodyItem => ({ kind: 'block', block }))
  if (!options.changesOnly || blocks.length === 0) return all

  const headingChanged = section.heading !== undefined && isChangedBlock(section.heading, options)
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

export interface ResultSummary {
  modified: number
  added: number
  removed: number
  moved: number
  ignored: number
}

export function summarise(result: CompareResponse): ResultSummary {
  const summary: ResultSummary = { modified: 0, added: 0, removed: 0, moved: 0, ignored: 0 }
  for (const section of result.sections) {
    if (section.change === 'MODIFIED') summary.modified++
    if (section.change === 'ADDED') summary.added++
    if (section.change === 'REMOVED') summary.removed++
    if (section.moved) summary.moved++
    for (const block of section.heading ? [section.heading, ...section.blocks] : section.blocks) {
      summary.ignored += block.segments.filter((segment) => segment.type === 'SUPPRESSED').length
    }
  }
  return summary
}
