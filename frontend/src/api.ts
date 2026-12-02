// Workspace client for uploads and paged comparisons.

export type Algorithm = 'MYERS' | 'LCS'

export type IgnoreCategory = 'WHITESPACE' | 'CASE' | 'PUNCTUATION' | 'NUMBERING'

export interface IgnoreOptions {
  whitespace: boolean
  case: boolean
  punctuation: boolean
  numbering: boolean
}

export type ChangeType = 'UNCHANGED' | 'MODIFIED' | 'ADDED' | 'REMOVED'

export interface UploadWarning {
  code: 'NO_HEADINGS' | 'EMPTY_SECTION' | 'EMPTY_HEADING'
  sectionId?: string
}

export interface UploadResponse {
  fileId: string
  fileName: string
  sectionCount: number
  warnings: UploadWarning[]
}

export type DiffSegment = { index: number } & (
  | { type: 'EQUAL' | 'REMOVED' | 'ADDED'; text: string }
  | { type: 'SUPPRESSED'; originalText: string; revisedText: string; ignored: IgnoreCategory[] }
)

export interface BlockPart {
  id: string
  kind: 'HEADING' | 'PARAGRAPH'
  change: ChangeType
  originalParagraphId?: string
  revisedParagraphId?: string
  coarsened: boolean
  partIndex: number
  lastPart: boolean
  segments: DiffSegment[]
}

export interface PageSection {
  id: string
  change: ChangeType
  moved: boolean
  diffMode: 'WORD' | 'PARAGRAPH_ALIGNED' | 'WHOLE_SECTION'
  originalSectionId?: string
  originalIndex?: number
  originalLevel?: number
  revisedSectionId?: string
  revisedIndex?: number
  revisedLevel?: number
  label: string
  continuedBefore: boolean
  continuedAfter: boolean
  items: BlockPart[]
}

export interface ComparisonSettings {
  algorithm: Algorithm
  ignore: IgnoreOptions
}

export interface CompareRequest extends ComparisonSettings {
  oldFileId: string
  newFileId: string
}

export interface ResultSummary {
  modified: number
  added: number
  removed: number
  moved: number
  ignored: number
  coarsened: number
}

export interface ReviewAnchor {
  sectionId: string
  blockId: string | null
  partIndex: number
}

export interface ComparisonPage {
  position: number
  totalPages: number
  previousCursor: string | null
  nextCursor: string | null
  sections: PageSection[]
}

export interface CompareResponse extends CompareRequest {
  comparisonId: string
  summary: ResultSummary
  firstChange: ReviewAnchor | null
  page: ComparisonPage
}

export type UnavailableField = 'oldFileId' | 'newFileId'

/** An RFC 9457 problem returned by the API, or a network failure (status 0). */
export class ApiError extends Error {
  readonly status: number
  readonly code: string
  readonly title: string
  readonly unavailable: UnavailableField[]

  constructor(status: number, code: string, title: string, detail: string, unavailable: UnavailableField[] = []) {
    super(detail || title)
    this.status = status
    this.code = code
    this.title = title
    this.unavailable = unavailable
  }

  get isFileUnavailable(): boolean {
    return this.status === 404 && this.code === 'FILE_UNAVAILABLE'
  }

  get isResultUnavailable(): boolean {
    return this.status === 404 && this.code === 'RESULT_UNAVAILABLE'
  }
}

async function problem(response: Response): Promise<ApiError> {
  try {
    const body = await response.json()
    return new ApiError(
      response.status,
      String(body.code ?? 'UNKNOWN'),
      String(body.title ?? response.statusText),
      String(body.detail ?? ''),
      Array.isArray(body.unavailable) ? body.unavailable : [],
    )
  } catch {
    return new ApiError(response.status, 'UNKNOWN', response.statusText, `Request failed with status ${response.status}.`)
  }
}

async function send(input: string, init: RequestInit): Promise<Response> {
  let response: Response
  try {
    response = await fetch(input, { credentials: 'same-origin', ...init })
  } catch {
    throw new ApiError(0, 'NETWORK_ERROR', 'Network error', 'The server could not be reached.')
  }
  if (!response.ok) {
    throw await problem(response)
  }
  return response
}

export async function uploadFile(file: File): Promise<UploadResponse> {
  const form = new FormData()
  form.append('file', file, file.name)
  const response = await send('/upload', { method: 'POST', body: form })
  return response.json()
}

export async function compare(request: CompareRequest, signal: AbortSignal): Promise<CompareResponse> {
  const response = await send('/comparisons', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
    signal,
  })
  return response.json()
}

export async function readPage(comparisonId: string, cursor: string, signal: AbortSignal): Promise<ComparisonPage> {
  const params = new URLSearchParams({ cursor })
  const response = await send(`/comparisons/${encodeURIComponent(comparisonId)}/pages?${params}`, { signal })
  return response.json()
}
