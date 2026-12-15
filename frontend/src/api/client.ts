/**
 * Single HTTP client of the SPA. Every API call goes through the API Gateway.
 */

/** Non-2xx response returned by the gateway or by a service. */
export class ApiError extends Error {
  readonly status: number
  readonly body: unknown

  constructor(status: number, body: unknown) {
    super(`Request failed with status ${status}`)
    this.name = 'ApiError'
    this.status = status
    this.body = body
  }
}

/** The request never reached the gateway (network down, DNS, CORS rejected). There is no HTTP status. */
export class NetworkError extends Error {
  constructor(cause: unknown) {
    super('Could not reach the server', { cause })
    this.name = 'NetworkError'
  }
}

export interface RequestOptions {
  method?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE'
  /** Object sent as JSON, or a FormData sent as multipart (the browser sets the boundary). */
  body?: unknown
  /** Extra headers, such as Authorization and Idempotency-Key. */
  headers?: Record<string, string>
  /** 'include' sends and accepts cookies across origins, as the session routes of the IAM need. */
  credentials?: RequestCredentials
  signal?: AbortSignal
}

export interface HttpClient {
  request<T>(path: string, options?: RequestOptions): Promise<T>
}

export function createHttpClient(baseUrl: string, fetchFn: typeof fetch = fetch): HttpClient {
  const base = baseUrl.replace(/\/+$/, '')

  return {
    async request<T>(path: string, options: RequestOptions = {}): Promise<T> {
      const headers: Record<string, string> = { Accept: 'application/json', ...options.headers }
      let payload: BodyInit | undefined
      if (options.body instanceof FormData) {
        payload = options.body
      } else if (options.body !== undefined) {
        headers['Content-Type'] = 'application/json'
        payload = JSON.stringify(options.body)
      }

      let response: Response
      try {
        response = await fetchFn(base + path, {
          method: options.method ?? 'GET',
          headers,
          body: payload,
          signal: options.signal,
          ...(options.credentials && { credentials: options.credentials }),
        })
      } catch (error) {
        throw new NetworkError(error)
      }

      const responseBody = await readBody(response)
      if (!response.ok) {
        throw new ApiError(response.status, responseBody)
      }
      return responseBody as T
    },
  }
}

async function readBody(response: Response): Promise<unknown> {
  const text = await response.text()
  if (text === '') {
    return undefined
  }
  try {
    return JSON.parse(text)
  } catch {
    return text
  }
}

/** Client configured with the gateway URL defined at build time (VITE_API_URL). */
export const api = createHttpClient(import.meta.env.VITE_API_URL ?? 'http://localhost:8080')
