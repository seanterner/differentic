import type { ReactNode } from 'react'
import type { DiffSegment, IgnoreCategory, UnifiedBlock, UnifiedSection } from './api'
import { sectionBody, type ReviewOptions } from './review'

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
      return <del className="seg-removed">{segment.text}</del>
    case 'ADDED':
      return <ins className="seg-added">{segment.text}</ins>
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

function Segments({ block, showIgnored }: { block: UnifiedBlock; showIgnored: boolean }) {
  return (
    <>
      {block.segments.map((segment, index) => (
        <Segment key={index} segment={segment} showIgnored={showIgnored} />
      ))}
    </>
  )
}

function Badge({ children, tone = 'neutral' }: { children: ReactNode; tone?: 'neutral' | 'added' | 'removed' }) {
  return <span className={`badge badge-${tone}`}>{children}</span>
}

function SectionView({
  section,
  options,
  expanded,
  onExpand,
}: {
  section: UnifiedSection
  options: ReviewOptions
  expanded: ReadonlySet<string>
  onExpand: (key: string) => void
}) {
  const level = Math.min(Math.max(section.revisedLevel || section.originalLevel || 1, 1), 6)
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

  return (
    <section className={`doc-section doc-${section.change.toLowerCase()}`} data-section-id={section.id}>
      {section.heading ? (
        <div className={`doc-heading doc-h${level}`} role="heading" aria-level={level} data-block-id={section.heading.id}>
          <Segments block={section.heading} showIgnored={options.showIgnored} />
          {badges.length > 0 && <span className="badges">{badges}</span>}
        </div>
      ) : (
        badges.length > 0 && <div className="badges badges-standalone">{badges}</div>
      )}
      {sectionBody(section, options, expanded).map((item) =>
        item.kind === 'block' ? (
          <div
            key={item.block.id}
            className={`doc-block${item.block.coarsened ? ' doc-coarsened' : ''}`}
            data-block-id={item.block.id}
            title={item.block.coarsened ? 'Too large for word-level comparison: shown as a whole removal and addition.' : undefined}
          >
            <Segments block={item.block} showIgnored={options.showIgnored} />
          </div>
        ) : (
          <button key={item.key} type="button" className="collapsed" data-collapsed={item.key} onClick={() => onExpand(item.key)}>
            {item.wholeSection ? 'Unchanged section' : 'Unchanged'} · {item.count} {item.count === 1 ? 'paragraph' : 'paragraphs'} ·{' '}
            <span className="collapsed-action">Show</span>
          </button>
        ),
      )}
    </section>
  )
}

export function DiffView({
  sections,
  options,
  expanded,
  onExpand,
}: {
  sections: UnifiedSection[]
  options: ReviewOptions
  expanded: ReadonlySet<string>
  onExpand: (key: string) => void
}) {
  return (
    <article className="document" aria-label="Comparison result">
      {sections.length === 0 ? (
        <p className="document-empty">Both documents are empty.</p>
      ) : (
        sections.map((section) => (
          <SectionView key={section.id} section={section} options={options} expanded={expanded} onExpand={onExpand} />
        ))
      )}
    </article>
  )
}
