import { useCallback, useRef, useState } from 'react'
import {
  ApiError,
  compare,
  uploadFile,
  type Algorithm,
  type CompareResponse,
  type IgnoreOptions,
  type UnavailableField,
  type UploadWarning,
} from './api'

export type Side = 'original' | 'revised'

/** A selected browser file kept beside its current fileId, so expiry recovery can re-upload it. */
export interface Selection {
  file: File
  fileId?: string
  uploading: boolean
  error?: string
  sectionCount?: number
  warnings: UploadWarning[]
}

export type Selections = Record<Side, Selection | null>

export const DEFAULT_IGNORE: IgnoreOptions = { whitespace: false, case: false, punctuation: false, numbering: false }

const FIELD_SIDE: Record<UnavailableField, Side> = { oldFileId: 'original', newFileId: 'revised' }

/** Marks a failed upload; its message is shown beside the file, not in the comparison banner. */
class UploadFailed extends Error {}

/** useState with a ref that always holds the latest value, for reads inside async flows. */
function useLatest<T>(initial: T): [T, { readonly current: T }, (update: T | ((prev: T) => T)) => void] {
  const [value, setValue] = useState(initial)
  const ref = useRef(initial)
  const set = useCallback((update: T | ((prev: T) => T)) => {
    ref.current = typeof update === 'function' ? (update as (prev: T) => T)(ref.current) : update
    setValue(ref.current)
  }, [])
  return [value, ref, set]
}

export function useWorkspace() {
  const [selections, selectionsRef, setSelections] = useLatest<Selections>({ original: null, revised: null })
  const [algorithm, algorithmRef, setAlgorithmState] = useLatest<Algorithm>('MYERS')
  const [ignore, ignoreRef, setIgnoreState] = useLatest<IgnoreOptions>(DEFAULT_IGNORE)
  const [result, setResult] = useState<CompareResponse | null>(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)

  // One in-flight upload per side, shared by every caller that needs that side's ID.
  const inflight = useRef<Record<Side, { file: File; promise: Promise<string> } | null>>({
    original: null,
    revised: null,
  })
  // Uploads are dispatched one at a time: each starts only after the previous one has responded. When
  // the browser holds no live session (first visit, or a stale cookie after a server restart), the
  // first upload establishes the session and its cookie, so every later upload joins that session.
  const uploadQueue = useRef<Promise<unknown>>(Promise.resolve())
  // Each user action gets a run number; only the latest run may update the screen.
  const runCounter = useRef(0)
  const comparisonStarted = useRef(false)

  const updateSelection = useCallback(
    (side: Side, file: File, patch: Partial<Selection>) => {
      setSelections((prev) => {
        const current = prev[side]
        // Ignore results for a file the user has since replaced.
        if (!current || current.file !== file) return prev
        return { ...prev, [side]: { ...current, ...patch } }
      })
    },
    [setSelections],
  )

  const startUpload = useCallback(
    (side: Side, file: File): Promise<string> => {
      const existing = inflight.current[side]
      if (existing && existing.file === file) return existing.promise
      updateSelection(side, file, { uploading: true, error: undefined, fileId: undefined })
      const promise = uploadQueue.current
        .then(() => {
          // Skip a queued upload for a file the user has since replaced on this side.
          if (selectionsRef.current[side]?.file !== file) throw new Error('The selection changed.')
          return uploadFile(file)
        })
        .then(
          (response) => {
            updateSelection(side, file, {
              uploading: false,
              fileId: response.fileId,
              sectionCount: response.sectionCount,
              warnings: response.warnings,
            })
            return response.fileId
          },
          (cause: unknown) => {
            const message = cause instanceof Error ? cause.message : 'Upload failed.'
            updateSelection(side, file, { uploading: false, error: message })
            throw new UploadFailed(message)
          },
        )
        .finally(() => {
          if (inflight.current[side]?.promise === promise) inflight.current[side] = null
        })
      inflight.current[side] = { file, promise }
      uploadQueue.current = promise.catch(() => undefined)
      return promise
    },
    [selectionsRef, updateSelection],
  )

  /** Forgets an ID the server reported unavailable, unless the side already holds another one. */
  const markUnavailable = useCallback(
    (side: Side, staleId: string) => {
      setSelections((prev) => {
        const current = prev[side]
        if (!current || current.fileId !== staleId) return prev
        return { ...prev, [side]: { ...current, fileId: undefined } }
      })
    },
    [setSelections],
  )

  /** The side's current ID, uploading only when it has none yet. */
  const ensureId = useCallback(
    (side: Side): Promise<string> => {
      const selection = selectionsRef.current[side]
      if (!selection) return Promise.reject(new Error(`No ${side} file selected.`))
      if (selection.fileId) return Promise.resolve(selection.fileId)
      return startUpload(side, selection.file)
    },
    [selectionsRef, startUpload],
  )

  /** Replaces an expired ID by re-uploading the retained file, unless another run already did. */
  const refreshId = useCallback(
    (side: Side, staleId: string): Promise<string> => {
      const selection = selectionsRef.current[side]
      if (!selection) return Promise.reject(new Error(`No ${side} file selected.`))
      if (selection.fileId && selection.fileId !== staleId) return Promise.resolve(selection.fileId)
      return startUpload(side, selection.file)
    },
    [selectionsRef, startUpload],
  )

  const runCompare = useCallback(
    async (nextAlgorithm: Algorithm, nextIgnore: IgnoreOptions) => {
      const run = ++runCounter.current
      const current = () => run === runCounter.current
      comparisonStarted.current = true
      setBusy(true)
      setError(null)
      try {
        const [oldFileId, newFileId] = await Promise.all([ensureId('original'), ensureId('revised')])
        if (!current()) return
        const ids: Record<UnavailableField, string> = { oldFileId, newFileId }
        let response: CompareResponse
        try {
          response = await compare({ ...ids, algorithm: nextAlgorithm, ignore: nextIgnore })
        } catch (cause) {
          if (!(cause instanceof ApiError && cause.isFileUnavailable) || !current()) throw cause
          // Expiry recovery: re-upload only the named selections, keep the other ID, and retry once
          // with the failed request's settings. Stale IDs are dropped first so an overlapping run
          // waits for the replacements instead of sending them again.
          const fields = (['oldFileId', 'newFileId'] as const).filter((field) => cause.unavailable.includes(field))
          for (const field of fields) markUnavailable(FIELD_SIDE[field], ids[field])
          // One side at a time, so a failed upload stops recovery before the next one is sent.
          for (const field of fields) {
            ids[field] = await refreshId(FIELD_SIDE[field], ids[field])
            if (!current()) return
          }
          response = await compare({ ...ids, algorithm: nextAlgorithm, ignore: nextIgnore })
        }
        if (!current()) return
        // Discard a response that no longer matches the current selection.
        const selected = selectionsRef.current
        if (response.oldFileId !== selected.original?.fileId || response.newFileId !== selected.revised?.fileId) return
        setResult(response)
      } catch (cause) {
        if (!current()) return
        if (!(cause instanceof UploadFailed)) {
          setError(cause instanceof Error ? cause.message : 'The comparison failed.')
        }
      } finally {
        if (current()) setBusy(false)
      }
    },
    [ensureId, markUnavailable, refreshId, selectionsRef, setResult],
  )

  const selectFile = useCallback(
    (side: Side, file: File) => {
      runCounter.current++ // A new selection invalidates any comparison in flight.
      comparisonStarted.current = false
      setBusy(false)
      setError(null)
      setResult(null)
      setSelections((prev) => ({ ...prev, [side]: { file, uploading: true, warnings: [] } }))
      startUpload(side, file).catch(() => {
        // The error is shown beside the file.
      })
    },
    [setResult, setSelections, startUpload],
  )

  const runCurrent = useCallback(
    () => runCompare(algorithmRef.current, ignoreRef.current),
    [algorithmRef, ignoreRef, runCompare],
  )

  // Once Compare has been clicked for these files, setting changes supersede the current run.
  const setAlgorithm = useCallback(
    (next: Algorithm) => {
      if (next === algorithmRef.current) return
      setAlgorithmState(next)
      if (comparisonStarted.current) void runCompare(next, ignoreRef.current)
    },
    [algorithmRef, ignoreRef, runCompare, setAlgorithmState],
  )

  const setIgnore = useCallback(
    (key: keyof IgnoreOptions, value: boolean) => {
      const next = { ...ignoreRef.current, [key]: value }
      setIgnoreState(next)
      if (comparisonStarted.current) void runCompare(algorithmRef.current, next)
    },
    [algorithmRef, ignoreRef, runCompare, setIgnoreState],
  )

  const ready = selections.original !== null && selections.revised !== null

  return { selections, algorithm, ignore, result, busy, error, ready, selectFile, compare: runCurrent, setAlgorithm, setIgnore }
}
