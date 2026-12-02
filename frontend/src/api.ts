// Client for the phase 6 API. See design.md: Upload HTTP contract and Comparison HTTP contract.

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

export type DiffSegment =
  | { type: 'EQUAL' | 'REMOVED' | 'ADDED'; text: string }
  | { type: 'SUPPRESSED'; originalText: string; revisedText: string; ignored: IgnoreCategory[] }

export interface UnifiedBlock {
  id: string
  kind: 'HEADING' | 'PARAGRAPH'
  change: ChangeType
  originalParagraphId?: string
  revisedParagraphId?: string
  coarsened: boolean
  segments: DiffSegment[]
}

export interface UnifiedSection {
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
  heading?: UnifiedBlock
  blocks: UnifiedBlock[]
}

export interface CompareRequest {
  oldFileId: string
  newFileId: string
  algorithm: Algorithm
  ignore: IgnoreOptions
}

export interface CompareResponse {
  comparisonId: string
  oldFileId: string
  newFileId: string
  algorithm: Algorithm
  ignore: IgnoreOptions
  sections: UnifiedSection[]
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

export async function compare(request: CompareRequest): Promise<CompareResponse> {
  const response = await send('/compare', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  })
  return response.json()
}
