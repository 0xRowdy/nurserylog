export class RequestError extends Error {
  status: number
  constructor(message: string, status: number) {
    super(message)
    this.status = status
  }
}

export type ApiRequest = <T = unknown>(path: string, method?: string, body?: unknown) => Promise<T>

export function createApiClient(options: {
  fetch?: typeof fetch
  onUnauthorized?: () => void
} = {}): ApiRequest {
  return async function request<T = unknown>(path: string, method = 'GET', body?: unknown): Promise<T> {
    const fetchFn = options.fetch ?? ((input: RequestInfo | URL, init?: RequestInit) => globalThis.fetch(input, init))
    let response: Response
    try {
      response = await fetchFn(path === 'status' ? '/api/status' : '/api/obb/' + path, {
        method, cache: 'no-store', credentials: 'same-origin', signal: AbortSignal.timeout(30_000),
        headers: method === 'GET' ? {} : { 'Content-Type': 'application/json' },
        body: body === undefined ? undefined : JSON.stringify(body),
      })
    } catch {
      throw new RequestError('Can’t reach your family server. Check your connection and try again.', 0)
    }
    if (response.status === 401) options.onUnauthorized?.()
    const json = await response.json().catch(() => null)
    if (!response.ok) throw new RequestError(json?.error || 'The server could not complete that request. Try again.', response.status)
    return json as T
  }
}

export const message = (error: unknown) => error instanceof Error ? error.message : 'Something went wrong. Please try again.'
