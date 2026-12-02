// Records every request the page sends to the Differentic origin, with the request body, the
// Cookie header that went out, and the response status, body, and Set-Cookie header.

import type { Page, Request } from '@playwright/test'

export interface ApiCall {
  method: string
  path: string
  /** Parsed JSON request body for /comparisons; the raw body (if any) otherwise. */
  body: unknown
  cookie: string | undefined
  status: number | undefined
  responseBody: unknown
  setCookie: string | undefined
  /** Position of the request's dispatch in the page's ordered stream of request and response events. */
  sentSeq: number
  /** Position of its response headers in the same stream; undefined when no response arrived. */
  respondedSeq: number | undefined
}

/** The `JSESSIONID` carried by a `Cookie` or `Set-Cookie` header, if any. */
export function sessionId(header: string | undefined): string | undefined {
  return header?.match(/(?:^|[;,\s])JSESSIONID=([^;,\s]+)/)?.[1]
}

export interface ApiRecorder {
  /** Every finished request to the server origin, in completion order. */
  readonly calls: ApiCall[]
  uploads(): ApiCall[]
  compares(): ApiCall[]
  /** Resolves once no recorded request is still in flight. */
  settled(): Promise<void>
}

export function recordApi(page: Page, origin: string): ApiRecorder {
  const calls: ApiCall[] = []
  const pending = new Set<Promise<void>>()
  const base = new URL(origin)
  // Request and response events arrive in browser order, so one counter orders dispatches and responses.
  let seq = 0
  const sent = new WeakMap<Request, number>()
  const responded = new WeakMap<Request, number>()
  page.on('request', (request) => sent.set(request, ++seq))
  page.on('response', (response) => responded.set(response.request(), ++seq))

  const record = async (request: Request) => {
    const url = new URL(request.url())
    if (url.origin !== base.origin) return
    const response = await request.response()
    const headers = await request.allHeaders()
    const responseHeaders = response ? await response.allHeaders() : {}
    let body: unknown = request.postData() ?? undefined
    if (url.pathname === '/comparisons' && typeof body === 'string') body = JSON.parse(body)
    let responseBody: unknown
    if (response && (url.pathname === '/upload' || url.pathname === '/comparisons')) {
      try {
        responseBody = await response.json()
      } catch {
        responseBody = undefined
      }
    }
    calls.push({
      method: request.method(),
      path: url.pathname,
      body,
      cookie: headers.cookie,
      status: response?.status(),
      responseBody,
      setCookie: responseHeaders['set-cookie'],
      sentSeq: sent.get(request) ?? 0,
      respondedSeq: responded.get(request),
    })
  }

  const track = (request: Request) => {
    const work = record(request).finally(() => pending.delete(work))
    pending.add(work)
  }
  page.on('requestfinished', track)
  page.on('requestfailed', track)

  return {
    calls,
    uploads: () => calls.filter((call) => call.method === 'POST' && call.path === '/upload'),
    compares: () => calls.filter((call) => call.method === 'POST' && call.path === '/comparisons'),
    async settled() {
      while (pending.size > 0) await Promise.all([...pending])
    },
  }
}
