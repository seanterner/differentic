import { useCallback, useRef, useState } from 'react'
import {
  ApiError,
  compare,
  readPage,
  uploadFile,
  type Algorithm,
  type ComparisonPage,
  type ComparisonSettings,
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
const PAGE_CACHE_SIZE = 4

interface ReviewPage {
  id: number
  response: CompareResponse
  page: ComparisonPage
  run: number | null
}

interface PageRead {
  cursor: string
  controller: AbortController
  promise: Promise<ComparisonPage>
}

interface PageFailure {
  message: string
  cursor: string | null
}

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
  const [submitted, setSubmitted] = useState<ComparisonSettings | null>(null)
  const [review, reviewRef, setReview] = useLatest<ReviewPage | null>(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [pageLoading, setPageLoading] = useState(false)
  const [pageFailure, setPageFailure] = useState<PageFailure | null>(null)

  const activeRun = useRef<{ id: number; controller: AbortController; startedAt: number } | null>(null)
  const viewCounter = useRef(0)
  const pageCache = useRef(new Map<string, ComparisonPage>())
  const pageRead = useRef<PageRead | null>(null)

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

  const stopPageRead = useCallback(() => {
    pageRead.current?.controller.abort()
    pageRead.current = null
    setPageLoading(false)
  }, [])

  const cachePage = useCallback((cursor: string, page: ComparisonPage) => {
    const cache = pageCache.current
    cache.delete(cursor)
    cache.set(cursor, page)
    const oldest = cache.keys().next().value
    if (cache.size > PAGE_CACHE_SIZE && oldest !== undefined) cache.delete(oldest)
  }, [])

  const requestPage = useCallback((view: ReviewPage, cursor: string): PageRead => {
    const previous = pageRead.current
    if (previous?.cursor === cursor) return previous
    previous?.controller.abort()
    const controller = new AbortController()
    const promise = readPage(view.response.comparisonId, cursor, controller.signal)
      .then((page) => {
        if (!controller.signal.aborted && reviewRef.current === view) {
          // The neighbor's cursor to the current page lets us cache the initial POST page as well.
          const back = page.position > view.page.position ? page.previousCursor : page.nextCursor
          if (back !== null) cachePage(back, view.page)
          cachePage(cursor, page)
        }
        return page
      })
      .finally(() => {
        if (pageRead.current?.controller === controller) pageRead.current = null
      })
    const request = { cursor, controller, promise }
    pageRead.current = request
    return request
  }, [cachePage, reviewRef])

  const goToPage = useCallback(async (cursor: string) => {
    const view = reviewRef.current
    if (!view || activeRun.current) return
    setPageFailure(null)
    const showPage = (page: ComparisonPage) => {
      setReview({ ...view, id: ++viewCounter.current, page, run: null })
    }
    const cached = pageCache.current.get(cursor)
    if (cached) {
      stopPageRead()
      cachePage(cursor, cached)
      showPage(cached)
      return
    }
    const request = requestPage(view, cursor)
    const current = () => !request.controller.signal.aborted && reviewRef.current === view && !activeRun.current
    setPageLoading(true)
    try {
      const page = await request.promise
      if (!current()) return
      setPageLoading(false)
      showPage(page)
    } catch (cause) {
      if (!current()) return
      setPageLoading(false)
      if (cause instanceof ApiError && cause.isResultUnavailable) {
        pageCache.current.clear()
        setPageFailure({ message: 'This comparison is no longer available. Click Compare to rebuild it using the selected files.', cursor: null })
      } else {
        const detail = cause instanceof Error ? cause.message : 'Please try again.'
        setPageFailure({ message: `Could not load the page. ${detail}`, cursor })
      }
    }
  }, [cachePage, requestPage, reviewRef, setReview, stopPageRead])

  const reviewReady = useCallback((id: number) => {
    const view = reviewRef.current
    if (!view || view.id !== id) return
    const run = activeRun.current
    if (run) {
      if (view.run !== run.id) return
      performance.measure('differentic.review', { start: run.startedAt })
      activeRun.current = null
      setBusy(false)
    }
    const next = view.page.nextCursor
    if (next !== null && !pageCache.current.has(next)) {
      void requestPage(view, next).promise.catch(() => undefined)
    }
  }, [requestPage, reviewRef])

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
    async (settings: ComparisonSettings) => {
      const run = ++runCounter.current
      const current = () => run === runCounter.current
      activeRun.current?.controller.abort()
      const controller = new AbortController()
      activeRun.current = { id: run, controller, startedAt: performance.now() }
      stopPageRead()
      setPageFailure(null)
      setSubmitted(settings)
      setBusy(true)
      setError(null)
      let rendering = false
      try {
        const [oldFileId, newFileId] = await Promise.all([ensureId('original'), ensureId('revised')])
        if (!current()) return
        const ids: Record<UnavailableField, string> = { oldFileId, newFileId }
        let response: CompareResponse
        try {
          response = await compare({ ...ids, ...settings }, controller.signal)
        } catch (cause) {
          if (!(cause instanceof ApiError && cause.isFileUnavailable) || !current()) throw cause
          // Expiry recovery: re-upload only the named selections, keep the other ID, and retry once
          // with the failed request's settings. Stale IDs are dropped first so an overlapping run
          // waits for the replacements instead of sending them again.
          const fields = (['oldFileId', 'newFileId'] as const).filter((field) => cause.unavailable.includes(field))
          if (fields.length === 0) throw cause
          for (const field of fields) markUnavailable(FIELD_SIDE[field], ids[field])
          // One side at a time, so a failed upload stops recovery before the next one is sent.
          for (const field of fields) {
            ids[field] = await refreshId(FIELD_SIDE[field], ids[field])
            if (!current()) return
          }
          response = await compare({ ...ids, ...settings }, controller.signal)
        }
        if (!current()) return
        // Discard a response that no longer matches the current selection.
        const selected = selectionsRef.current
        if (response.oldFileId !== selected.original?.fileId || response.newFileId !== selected.revised?.fileId) return
        pageCache.current.clear()
        setReview({ id: ++viewCounter.current, response, page: response.page, run })
        rendering = true
      } catch (cause) {
        if (!current()) return
        if (!(cause instanceof UploadFailed)) {
          setError(cause instanceof Error ? cause.message : 'The comparison failed.')
        }
      } finally {
        if (current() && !rendering) {
          activeRun.current = null
          setBusy(false)
        }
      }
    },
    [ensureId, markUnavailable, refreshId, selectionsRef, setReview, stopPageRead],
  )

  const selectFile = useCallback(
    (side: Side, file: File) => {
      runCounter.current++ // A new selection invalidates any comparison in flight.
      activeRun.current?.controller.abort()
      activeRun.current = null
      stopPageRead()
      pageCache.current.clear()
      setPageFailure(null)
      setSubmitted(null)
      setBusy(false)
      setError(null)
      setReview(null)
      setSelections((prev) => ({ ...prev, [side]: { file, uploading: true, warnings: [] } }))
      startUpload(side, file).catch(() => {
        // The error is shown beside the file.
      })
    },
    [setReview, setSelections, startUpload, stopPageRead],
  )

  const runCurrent = useCallback(
    () => runCompare({ algorithm: algorithmRef.current, ignore: ignoreRef.current }),
    [algorithmRef, ignoreRef, runCompare],
  )

  const setIgnore = useCallback(
    (key: keyof IgnoreOptions, value: boolean) => {
      setIgnoreState((previous) => ({ ...previous, [key]: value }))
    },
    [setIgnoreState],
  )

  const ready = selections.original !== null && selections.revised !== null
  const canApply = ready && submitted !== null && (submitted.algorithm !== algorithm ||
    (Object.keys(ignore) as (keyof IgnoreOptions)[]).some((key) => submitted.ignore[key] !== ignore[key]))

  return {
    selections, algorithm, ignore, review, busy, error, ready, canApply, pageLoading, pageFailure,
    selectFile, compare: runCurrent, setAlgorithm: setAlgorithmState, setIgnore, goToPage, reviewReady,
  }
}
