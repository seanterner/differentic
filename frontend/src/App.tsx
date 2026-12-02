import { useRef, useState, type ReactNode } from 'react'
import type { Algorithm, IgnoreOptions } from './api'
import folderIcon from './assets/file-picker.webp'
import logo from './assets/logo.png'
import { DiffView } from './DiffView'
import { summarise } from './review'
import { useWorkspace, type Selection, type Side } from './useWorkspace'

const ACCEPT = '.md,.markdown,.txt'

const GROUPING_OPTIONS: [Algorithm, string][] = [
  ['MYERS', 'Shortest Sequence'],
  ['LCS', 'Longest Sequence'],
]

const IGNORE_LABELS: [keyof IgnoreOptions, string][] = [
  ['whitespace', 'Whitespace'],
  ['case', 'Case'],
  ['punctuation', 'Punctuation'],
  ['numbering', 'Heading & list numbering'],
]

const WARNING_LABELS: Record<string, string> = {
  NO_HEADINGS: 'no headings',
  EMPTY_SECTION: 'empty section',
  EMPTY_HEADING: 'empty heading',
}

function FilePicker({ side, selection, onSelect }: {
  side: Side
  selection: Selection | null
  onSelect: (side: Side, file: File) => void
}) {
  const input = useRef<HTMLInputElement>(null)
  const label = side === 'original' ? 'File 1' : 'File 2'
  const action = `Select ${label} (${side})`
  const sectionCount = selection && !selection.uploading && !selection.error ? selection.sectionCount : undefined
  const status = selection?.uploading
    ? 'Uploading…'
    : selection?.error || (sectionCount === undefined ? '' : `${sectionCount} ${sectionCount === 1 ? 'section' : 'sections'}`)
  const warnings = sectionCount === undefined
    ? ''
    : [...new Set(selection?.warnings.map((warning) => WARNING_LABELS[warning.code] ?? warning.code))].join(', ')
  return (
    <div className="file-picker">
      <input
        ref={input}
        type="file"
        accept={ACCEPT}
        hidden
        data-side={side}
        onChange={(event) => {
          const file = event.target.files?.[0]
          event.target.value = '' // Allow re-selecting the same file.
          if (file) onSelect(side, file)
        }}
      />
      <button type="button" className="btn file-picker-button" aria-label={action} title={action} onClick={() => input.current?.click()}>
        <img src={folderIcon} alt="" width={27} height={27} />
      </button>
      <span className="file-label">{label}:</span>
      <div className="file-info" aria-live="polite">
        {selection ? (
          <>
            <span className="file-name" data-testid={`${side}-name`} title={selection.file.name}>
              {selection.file.name}
            </span>
            {status && (
              <span className={`file-status${selection.error ? ' file-error' : ''}`} title={selection.error}>
                {` / ${status}`}
              </span>
            )}
            {warnings && <span className="file-status file-warning" title={warnings}>{` · ${warnings}`}</span>}
          </>
        ) : (
          <span className="file-placeholder">No file selected</span>
        )}
      </div>
    </div>
  )
}

function Toggle({ checked, onChange, disabled, children, name }: {
  checked: boolean
  onChange: (checked: boolean) => void
  disabled?: boolean
  children: ReactNode
  name: string
}) {
  return (
    <label className={`toggle${checked ? ' toggle-on' : ''}${disabled ? ' toggle-disabled' : ''}`}>
      <input type="checkbox" name={name} checked={checked} disabled={disabled} onChange={(event) => onChange(event.target.checked)} />
      <span className="toggle-track" aria-hidden="true">
        <span className="toggle-thumb" />
      </span>
      {children}
    </label>
  )
}

function App() {
  const workspace = useWorkspace()
  const { selections, algorithm, ignore, result, busy, error, ready } = workspace
  const [changesOnly, setChangesOnly] = useState(false)
  const [showIgnored, setShowIgnored] = useState(false)
  const [expanded, setExpanded] = useState<{ comparisonId: string | null; keys: ReadonlySet<string> }>({
    comparisonId: null,
    keys: new Set(),
  })
  // Expansions belong to one loaded result and reset when a new one arrives.
  const expandedKeys = expanded.comparisonId === result?.comparisonId ? expanded.keys : new Set<string>()
  const expand = (key: string) =>
    setExpanded({ comparisonId: result?.comparisonId ?? null, keys: new Set([...expandedKeys, key]) })

  const summary = result ? summarise(result) : null

  return (
    <main className="app">
      <header className="app-header">
        <img src={logo} alt="" className="app-logo" width={48} height={48} />
        <h1>Differentic</h1>
      </header>

      <section className="file-row" aria-label="Files">
        <FilePicker side="original" selection={selections.original} onSelect={workspace.selectFile} />
        <FilePicker side="revised" selection={selections.revised} onSelect={workspace.selectFile} />
        <button type="button" className="btn btn-primary" disabled={!ready || busy} onClick={() => void workspace.compare()}>
          {busy ? 'Comparing…' : 'Compare'}
        </button>
      </section>

      <section className="settings" aria-label="Comparison settings" aria-describedby="comparison-settings-hint">
        <div className="setting-group" role="radiogroup" aria-labelledby="grouping-label">
          <span className="setting-label" id="grouping-label">Diff Grouping</span>
          <div className="segmented">
            {GROUPING_OPTIONS.map(([value, label]) => (
              <label key={value} className={`segment${algorithm === value ? ' segment-on' : ''}`}>
                <input
                  type="radio"
                  name="algorithm"
                  value={value}
                  checked={algorithm === value}
                  onChange={() => workspace.setAlgorithm(value)}
                />
                {label}
              </label>
            ))}
          </div>
        </div>
        <div className="setting-group" role="group" aria-label="Ignore">
          <span className="setting-label">Ignore</span>
          {IGNORE_LABELS.map(([key, label]) => (
            <Toggle key={key} name={`ignore-${key}`} checked={ignore[key]} onChange={(value) => workspace.setIgnore(key, value)}>
              {label}
            </Toggle>
          ))}
        </div>
        <p className="settings-hint" id="comparison-settings-hint">
          After you click Compare, settings update the result automatically.
        </p>
      </section>

      <section className="review-bar" aria-label="Review">
        <Toggle name="changes-only" checked={changesOnly} onChange={setChangesOnly} disabled={!result}>
          Changes only
        </Toggle>
        <Toggle name="show-ignored" checked={showIgnored} onChange={setShowIgnored} disabled={!result}>
          Show ignored differences
        </Toggle>
        {summary && (
          <span className="summary" data-testid="summary">
            {summary.modified} modified · {summary.added} added · {summary.removed} removed · {summary.moved} moved ·{' '}
            {summary.ignored} ignored {summary.ignored === 1 ? 'difference' : 'differences'}
          </span>
        )}
      </section>

      {error && (
        <div className="error-banner" role="alert">
          {error}
        </div>
      )}

      <div className={`result${busy && result ? ' result-busy' : ''}`} aria-busy={busy} data-comparison-id={result?.comparisonId}>
        {result ? (
          <DiffView sections={result.sections} options={{ changesOnly, showIgnored }} expanded={expandedKeys} onExpand={expand} />
        ) : (
          <div className="document document-placeholder">
            {busy ? 'Comparing files…' : ready ? 'Press Compare to see the differences.' : 'Select two files to compare.'}
          </div>
        )}
      </div>
    </main>
  )
}

export default App
