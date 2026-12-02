import { Fragment, useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState, type ReactNode } from 'react'
import type { BlockPart, DiffSegment, IgnoreCategory, PageSection, ReviewAnchor } from './api'
import { sectionBody, type BodyItem, type ReviewOptions } from './review'

const ROW_ESTIMATE = 46
const OVERSCAN = 144

type RowItem = BodyItem | { kind: 'marker' }

interface Row {
  key: string
  section: PageSection
  item: RowItem
  firstInSection: boolean
  spaceBefore: boolean
}

const CATEGORY_LABEL: Record<IgnoreCategory, string> = {
  WHITESPACE: 'whitespace',
  CASE: 'case',
  PUNCTUATION: 'punctuation',
  NUMBERING: 'numbering',
}

function ignoredTitle(segment: Extract<DiffSegment, { type: 'SUPPRESSED' }>): string {
  const categories = segment.ignored.map((category) => CATEGORY_LABEL[category]).join(', ')
  return `Ignored ${categories}: ${JSON.stringify(segment.originalText)} → ${JSON.stringify(segment.revisedText)}`
}

function Segment({ segment, showIgnored }: { segment: DiffSegment; showIgnored: boolean }) {
  switch (segment.type) {
    case 'EQUAL':
      return <>{segment.text}</>
    case 'REMOVED':
      return <del className="seg-removed" data-review-change>{segment.text}</del>
    case 'ADDED':
      return <ins className="seg-added" data-review-change>{segment.text}</ins>
    case 'SUPPRESSED': {
      const title = ignoredTitle(segment)
      if (showIgnored) {
        return (
          <span className="seg-ignored-shown" title={title} data-ignored={segment.ignored.join(' ')}>
            {segment.originalText && <del className="seg-removed seg-ign">{segment.originalText}</del>}
            {segment.revisedText && <ins className="seg-added seg-ign">{segment.revisedText}</ins>}
          </span>
        )
      }
      return segment.revisedText ? (
        <span className="seg-ignored" title={title} data-ignored={segment.ignored.join(' ')}>
          {segment.revisedText}
        </span>
      ) : (
        <span className="seg-ignored-gap" title={title} data-ignored={segment.ignored.join(' ')} aria-label={title} />
      )
    }
  }
}

function Segments({ block, showIgnored }: { block: BlockPart; showIgnored: boolean }) {
  return (
    <>
      {block.segments.map((segment, index) => (
        <Segment key={index} segment={segment} showIgnored={showIgnored} />
      ))}
    </>
  )
}

function Badge({ children, tone = 'neutral' }: { children: ReactNode; tone?: 'neutral' | 'added' | 'removed' }) {
  return <span className={`badge badge-${tone}`} data-review-badge>{children}</span>
}

function sectionBadges(section: PageSection): ReactNode[] {
  const levelChanged =
    section.originalLevel !== undefined &&
    section.revisedLevel !== undefined &&
    section.originalLevel > 0 &&
    section.revisedLevel > 0 &&
    section.originalLevel !== section.revisedLevel
  const badges: ReactNode[] = []
  if (section.change === 'ADDED') badges.push(<Badge key="a" tone="added">Added section</Badge>)
  if (section.change === 'REMOVED') badges.push(<Badge key="r" tone="removed">Removed section</Badge>)
  if (section.moved) badges.push(<Badge key="m">Moved</Badge>)
  if (levelChanged) badges.push(<Badge key="l">{`H${section.originalLevel} → H${section.revisedLevel}`}</Badge>)
  return badges
}

function rowsFor(sections: PageSection[], options: ReviewOptions, expanded: ReadonlySet<string>): Row[] {
  return sections.flatMap((section, index) => {
    const headings = section.items.filter((item) => item.kind === 'HEADING')
    const hasBadges = section.change === 'ADDED' || section.change === 'REMOVED' || section.moved
    const items: RowItem[] = headings.map((block) => ({ kind: 'block', block }))
    if (section.continuedBefore || (headings.length === 0 && (hasBadges || section.items.length === 0))) {
      items.unshift({ kind: 'marker' })
    }
    items.push(...sectionBody(section, options, expanded))
    return items.map((item, itemIndex) => ({
      key: item.kind === 'block' ? `${item.block.id}:${item.block.partIndex}` :
        item.kind === 'collapsed' ? item.key : `${section.id}:marker`,
      section,
      item,
      firstInSection: itemIndex === 0,
      spaceBefore: itemIndex === 0 && index > 0,
    }))
  })
}

function RowView({ row, showIgnored, onExpand }: {
  row: Row
  showIgnored: boolean
  onExpand: (key: string) => void
}) {
  const { item, section } = row
  if (item.kind === 'marker') {
    const badges = section.continuedBefore ? [] : sectionBadges(section)
    return section.continuedBefore ? (
      <p className="section-continuation">{section.label || 'Untitled section'} · continued</p>
    ) : (
      <div className="badges badges-standalone">{badges}</div>
    )
  }
  if (item.kind === 'collapsed') {
    return (
      <button type="button" className="collapsed" data-collapsed={item.key} onClick={() => onExpand(item.key)}>
        {item.wholeSection ? 'Unchanged section' : 'Unchanged'} · {item.count} {item.count === 1 ? 'paragraph' : 'paragraphs'} ·{' '}
        <span className="collapsed-action">Show</span>
      </button>
    )
  }
  const { block } = item
  if (block.kind === 'HEADING') {
    const level = Math.min(Math.max(section.revisedLevel || section.originalLevel || 1, 1), 6)
    const badges = row.firstInSection ? sectionBadges(section) : []
    return (
      <div className={`doc-heading doc-h${level}${block.lastPart ? '' : ' doc-block-continues'}`} role="heading" aria-level={level} data-block-id={block.id} data-part-index={block.partIndex}>
        <Segments block={block} showIgnored={showIgnored} />
        {badges.length > 0 && <span className="badges">{badges}</span>}
      </div>
    )
  }
  return (
    <div
      className={`doc-block${block.coarsened ? ' doc-coarsened' : ''}${block.lastPart ? '' : ' doc-block-continues'}`}
      data-block-id={block.id}
      data-part-index={block.partIndex}
      title={block.coarsened ? 'Too large for word-level comparison: shown as a whole removal and addition.' : undefined}
    >
      <Segments block={block} showIgnored={showIgnored} />
    </div>
  )
}

export function DiffView({
  sections,
  anchor,
  viewId,
  onReviewable,
  options,
  expanded,
  onExpand,
}: {
  sections: PageSection[]
  anchor: ReviewAnchor | null
  viewId: number
  onReviewable: (viewId: number) => void
  options: ReviewOptions
  expanded: ReadonlySet<string>
  onExpand: (key: string) => void
}) {
  const article = useRef<HTMLElement>(null)
  const [sizes, setSizes] = useState<Record<string, number>>({})
  const [viewport, setViewport] = useState<{ top: number | null; height: number; atEnd: boolean }>({
    top: null, height: 400, atEnd: false,
  })
  const previousLayout = useRef<{ rows: Row[]; offsets: number[]; initial: boolean } | null>(null)
  const { changesOnly, showIgnored } = options
  const rows = useMemo(() => rowsFor(sections, { changesOnly, showIgnored }, expanded), [sections, changesOnly, showIgnored, expanded])
  const offsets = useMemo(() => {
    const next = [0]
    for (const row of rows) next.push(next[next.length - 1] + (sizes[row.key] ?? ROW_ESTIMATE))
    return next
  }, [rows, sizes])
  const anchorIndex = anchor === null ? -1 : rows.findIndex((row) => row.section.id === anchor.sectionId && (
    anchor.blockId === null ? row.firstInSection :
      row.item.kind === 'block' && row.item.block.id === anchor.blockId && row.item.block.partIndex === anchor.partIndex
  ))
  const top = viewport.top ?? offsets[Math.max(anchorIndex, 0)]
  const firstOffset = offsets.findIndex((offset) => offset > top - OVERSCAN)
  const first = Math.max(0, (firstOffset < 0 ? rows.length : firstOffset) - 1)
  const afterLast = offsets.findIndex((offset) => offset >= top + viewport.height + OVERSCAN)
  const end = afterLast < 0 ? rows.length : afterLast

  const syncViewport = useCallback(() => {
    const element = article.current
    if (!element) return
    const { scrollTop, clientHeight, scrollHeight } = element
    const atEnd = scrollTop > 0 && scrollHeight - clientHeight - scrollTop <= 1
    const active = document.activeElement
    if (active && element.contains(active)) {
      const focusedRow = active.closest<HTMLElement>('[data-window-row]')
      const bounds = focusedRow?.getBoundingClientRect()
      const viewportBounds = element.getBoundingClientRect()
      if (bounds && (bounds.bottom < viewportBounds.top || bounds.top > viewportBounds.bottom)) {
        element.focus({ preventScroll: true })
      }
    }
    setViewport((previous) => previous.top === scrollTop && previous.height === clientHeight && previous.atEnd === atEnd
      ? previous : { top: scrollTop, height: clientHeight, atEnd })
  }, [])

  useLayoutEffect(() => {
    const element = article.current
    if (!element) return
    const fit = () => {
      const top = element.getBoundingClientRect().top + window.scrollY
      element.style.setProperty('--review-top', `${top}px`)
    }
    fit()
    const observer = new ResizeObserver(fit)
    observer.observe(element.closest('main') ?? element)
    window.addEventListener('resize', fit)
    return () => {
      observer.disconnect()
      window.removeEventListener('resize', fit)
    }
  }, [])

  useLayoutEffect(() => {
    const element = article.current
    if (!element) return
    const previous = previousLayout.current
    const initial = previous === null
    if (initial || (previous?.initial && anchorIndex >= 0)) {
      const target = anchorIndex < 0 ? null : element.querySelector(`[data-window-row="${anchorIndex}"]`)
      // A single block part can be several screens tall. An inline highlight may also wrap.
      const change = target?.querySelector('[data-review-change]') ?? target?.querySelector('[data-review-badge]') ?? target
      const rect = change?.getClientRects()[0]
      if (rect) element.scrollTop += rect.top - element.getBoundingClientRect().top - 16
      const viewportBounds = element.getBoundingClientRect()
      const viewportTop = viewportBounds.top
      const changeTop = change?.getClientRects()[0]?.top ?? viewportTop
      if (viewportBounds.bottom > window.innerHeight || changeTop >= window.innerHeight) {
        element.scrollIntoView({ block: 'start' })
      }
    } else if (previous?.rows === rows && viewport.atEnd && end === rows.length) {
      // End can land on estimated content. Stay at the end when the final rows mount and grow.
      element.scrollTop = element.scrollHeight
    } else if (previous && previous.offsets !== offsets) {
      // Keep the visible row stable when an estimate above it is replaced by a measured height.
      const oldTop = previous.offsets.findIndex((offset) => offset > element.scrollTop) - 1
      const key = previous.rows[oldTop]?.key
      const newTop = key === undefined ? -1 : rows.findIndex((row) => row.key === key)
      if (newTop >= 0) element.scrollTop += offsets[newTop] - previous.offsets[oldTop]
    }
    previousLayout.current = { rows, offsets, initial }
    syncViewport()
  }, [anchorIndex, end, first, offsets, rows, syncViewport, viewport.atEnd])

  useLayoutEffect(() => {
    const element = article.current
    if (!element) return
    const measure = (elements: HTMLElement[]) => {
      const measurements = elements.map((row) => [row.dataset.rowKey!, row.getBoundingClientRect().height] as const)
      setSizes((previous) => measurements.some(([key, height]) => previous[key] !== height)
        ? { ...previous, ...Object.fromEntries(measurements) } : previous)
      syncViewport()
    }
    const mounted = Array.from(element.querySelectorAll<HTMLElement>('[data-window-row]'))
    measure(mounted)
    const observer = new ResizeObserver((entries) => {
      measure(entries.flatMap((entry) => entry.target === element ? [] : [entry.target as HTMLElement]))
    })
    observer.observe(element)
    for (const row of mounted) observer.observe(row)
    return () => observer.disconnect()
  }, [first, end, rows, syncViewport])

  useEffect(() => {
    // Let the anchored layout paint before reporting a successful review.
    let paint = 0
    const layout = requestAnimationFrame(() => { paint = requestAnimationFrame(() => onReviewable(viewId)) })
    return () => {
      cancelAnimationFrame(layout)
      cancelAnimationFrame(paint)
    }
  }, [onReviewable, viewId])

  const expand = (key: string) => {
    article.current?.focus({ preventScroll: true })
    onExpand(key)
  }

  const groups: { section: PageSection; rows: ReactNode[] }[] = []
  for (let index = first; index < end; index++) {
    const row = rows[index]
    if (groups.at(-1)?.section !== row.section) groups.push({ section: row.section, rows: [] })
    groups[groups.length - 1].rows.push(
      <div key={row.key} className={`window-row${row.spaceBefore ? ' window-row-section' : ''}`} data-window-row={index} data-row-key={row.key}>
        <RowView row={row} showIgnored={showIgnored} onExpand={expand} />
      </div>,
    )
  }
  return (
    <article ref={article} className="document document-window" aria-label="Comparison result" tabIndex={0} onScroll={syncViewport}>
      {sections.length === 0 ? (
        <p className="document-empty">Both documents are empty.</p>
      ) : (
        <Fragment>
          <div aria-hidden="true" style={{ height: offsets[first] }} />
          {groups.map(({ section, rows: visible }) => (
            <section key={section.id} className={`doc-section doc-${section.change.toLowerCase()}`} data-section-id={section.id}>
              {visible}
            </section>
          ))}
          <div aria-hidden="true" style={{ height: offsets[rows.length] - offsets[end] }} />
        </Fragment>
      )}
    </article>
  )
}
