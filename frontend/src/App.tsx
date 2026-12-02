import { useRef, useState, type ReactNode } from 'react'
import type { Algorithm, IgnoreOptions } from './api'
import logo from './assets/logo.png'
import { DiffView } from './DiffView'
import { summarise } from './review'
import { useWorkspace, type Selection, type Side } from './useWorkspace'

const ACCEPT = '.md,.markdown,.txt'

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

function FilePicker({ side, label, selection, onSelect }: {
  side: Side
  label: string
  selection: Selection | null
  onSelect: (side: Side, file: File) => void
}) {
  const input = useRef<HTMLInputElement>(null)
  const warnings = [...new Set(selection?.warnings.map((warning) => WARNING_LABELS[warning.code] ?? warning.code))]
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
      <button type="button" className="btn" onClick={() => input.current?.click()}>
        {label}
      </button>
      <div className="file-info" aria-live="polite">
        {selection ? (
          <>
            <span className="file-name" data-testid={`${side}-name`} title={selection.file.name}>
              {selection.file.name}
            </span>
            <span className={`file-status${selection.error ? ' file-error' : ''}`}>
              {selection.uploading
                ? 'Uploading…'
                : selection.error
                  ? selection.error
                  : selection.sectionCount !== undefined
                    ? `${selection.sectionCount} ${selection.sectionCount === 1 ? 'section' : 'sections'}` +
                      (warnings.length ? ` · ${warnings.join(', ')}` : '')
                    : ''}
            </span>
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
        <FilePicker side="original" label="Select original file" selection={selections.original} onSelect={workspace.selectFile} />
        <FilePicker side="revised" label="Select revised file" selection={selections.revised} onSelect={workspace.selectFile} />
        <button type="button" className="btn btn-primary" disabled={!ready || busy} onClick={() => void workspace.compare()}>
          {busy ? 'Comparing…' : 'Compare'}
        </button>
      </section>

      <section className="settings" aria-label="Comparison settings">
        <div className="setting-group" role="radiogroup" aria-label="Word algorithm">
          <span className="setting-label">Algorithm</span>
          <div className="segmented">
            {(['MYERS', 'LCS'] as Algorithm[]).map((value) => (
              <label key={value} className={`segment${algorithm === value ? ' segment-on' : ''}`}>
                <input
                  type="radio"
                  name="algorithm"
                  value={value}
                  checked={algorithm === value}
                  onChange={() => workspace.setAlgorithm(value)}
                />
                {value === 'MYERS' ? 'Myers' : 'LCS'}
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

      <div className={`result${busy && result ? ' result-busy' : ''}`} data-comparison-id={result?.comparisonId}>
        {result ? (
          <DiffView sections={result.sections} options={{ changesOnly, showIgnored }} expanded={expandedKeys} onExpand={expand} />
        ) : (
          <div className="document document-placeholder">
            {ready ? 'Press Compare to see the differences.' : 'Select an original and a revised file to compare.'}
          </div>
        )}
      </div>
    </main>
  )
}

export default App
