// Records every request the page sends to the Differentic origin, with the request body, the
// Cookie header that went out, and the response status, body, and Set-Cookie header.

import type { Page, Request } from '@playwright/test'

export interface ApiCall {
  method: string
  path: string
  /** Parsed JSON request body for /compare; the raw body (if any) otherwise. */
  body: unknown
  cookie: string | undefined
  status: number | undefined
  responseBody: unknown
  setCookie: string | undefined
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

  const record = async (request: Request) => {
    const url = new URL(request.url())
    if (url.origin !== base.origin) return
    const response = await request.response()
    const headers = await request.allHeaders()
    const responseHeaders = response ? await response.allHeaders() : {}
    let body: unknown = request.postData() ?? undefined
    if (url.pathname === '/compare' && typeof body === 'string') body = JSON.parse(body)
    let responseBody: unknown
    if (response && (url.pathname === '/upload' || url.pathname === '/compare')) {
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
    compares: () => calls.filter((call) => call.method === 'POST' && call.path === '/compare'),
    async settled() {
      while (pending.size > 0) await Promise.all([...pending])
    },
  }
}
