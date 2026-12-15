export class RequestError extends Error {
  status: number
  constructor(message: string, status: number) {
    super(message)
    this.status = status
  }
}

let expireSession: (() => void) | undefined

export function watchSession(expire: () => void) {
  expireSession = expire
  return () => { expireSession = undefined }
}

export async function api<T = unknown>(path: string, method = 'GET', body?: unknown): Promise<T> {
  const expire = expireSession
  let response: Response
  try {
    response = await fetch(path === 'status' ? '/api/status' : '/api/obb/' + path, {
      method, cache: 'no-store', credentials: 'same-origin', signal: AbortSignal.timeout(30_000),
      headers: method === 'GET' ? {} : { 'Content-Type': 'application/json' },
      body: body === undefined ? undefined : JSON.stringify(body),
    })
  } catch {
    throw new RequestError('Can’t reach your family server. Check your connection and try again.', 0)
  }
  // Ignore a late response from a previous sign-in.
  if (response.status === 401 && expire === expireSession) expire?.()
  const json = await response.json().catch(() => null)
  if (!response.ok) throw new RequestError(json?.error || 'The server could not complete that request. Try again.', response.status)
  return json
}

export const message = (error: unknown) => error instanceof Error ? error.message : 'Something went wrong. Please try again.'
