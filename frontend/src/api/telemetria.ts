/**
 * Lightweight asynchronous navigation tracking SDK for the SPA (US-41.2).
 *
 * Buffers navigation events in memory and sends them in batches to POST /api/telemetria/navegacao
 * using keepalive fetch so tracking never delays or interrupts customer navigation.
 */

export type TipoNavegacao = 'VISUALIZACAO_EVENTO' | 'SELECAO_ASSENTO' | 'INICIO_CHECKOUT'

export interface ItemNavegacao {
  eventoId: string
  tipo: TipoNavegacao
  setorId: string | null
  ocorridoEm: string
}

export interface LoteNavegacaoPayload {
  sessaoId: string
  eventos: ItemNavegacao[]
}

export interface TrackerOptions {
  baseUrl?: string
  fetchFn?: typeof fetch
  maxBatchSize?: number
  flushIntervalMs?: number
  getAccessToken?: () => string | null
  now?: () => Date
  storage?: Pick<Storage, 'getItem' | 'setItem'> | null
}

const SESSION_KEY = 'eventflow:telemetria:sessaoId'
const ENDPOINT = '/api/telemetria/navegacao'
const SERVER_MAX_BATCH = 50
const UUID_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

function isUuid(value: string): boolean {
  return UUID_PATTERN.test(value)
}

function generateId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID()
  }
  return `sess-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 10)}`
}

function defaultStorage(): Pick<Storage, 'getItem' | 'setItem'> | null {
  try {
    return typeof sessionStorage !== 'undefined' ? sessionStorage : null
  } catch {
    return null
  }
}

export interface TelemetriaTracker {
  readonly sessaoId: string
  trackVisualizacaoEvento(eventoId: string): void
  trackSelecaoAssento(eventoId: string, setorId: string): void
  trackInicioCheckout(eventoId: string, setorId?: string | null): void
  setAccessTokenProvider(provider: () => string | null): void
  flush(): void
  attachLifecycleListeners(): void
  detachLifecycleListeners(): void
  reset(): void
}

export function createTelemetriaTracker(options: TrackerOptions = {}): TelemetriaTracker {
  const base = (options.baseUrl ?? import.meta.env.VITE_API_URL ?? 'http://localhost:8080').replace(
    /\/+$/,
    '',
  )
  const maxBatchSize = Math.max(1, Math.min(options.maxBatchSize ?? 10, SERVER_MAX_BATCH))
  const flushIntervalMs = options.flushIntervalMs ?? 2000
  const now = options.now ?? (() => new Date())
  const storage = options.storage === undefined ? defaultStorage() : options.storage

  let tokenProvider: () => string | null = options.getAccessToken ?? (() => null)
  let queue: ItemNavegacao[] = []
  let timer: ReturnType<typeof setTimeout> | null = null
  let sessionId = resolveSessionId(storage)

  function resolveSessionId(store: Pick<Storage, 'getItem' | 'setItem'> | null): string {
    if (store) {
      try {
        const existing = store.getItem(SESSION_KEY)
        if (existing && existing.trim() !== '') {
          return existing
        }
        const created = generateId()
        store.setItem(SESSION_KEY, created)
        return created
      } catch {
        // Fallback to in-memory session id if storage is blocked.
      }
    }
    return generateId()
  }

  function clearTimer(): void {
    if (timer !== null) {
      clearTimeout(timer)
      timer = null
    }
  }

  function sendChunk(eventos: ItemNavegacao[]): void {
    const fetchFn = options.fetchFn ?? globalThis.fetch
    if (typeof fetchFn !== 'function') {
      return
    }
    const headers: Record<string, string> = { 'Content-Type': 'application/json' }
    const token = tokenProvider()
    if (token) {
      headers.Authorization = `Bearer ${token}`
    }
    const payload: LoteNavegacaoPayload = { sessaoId: sessionId, eventos }
    try {
      void Promise.resolve(
        fetchFn(`${base}${ENDPOINT}`, {
          method: 'POST',
          headers,
          body: JSON.stringify(payload),
          keepalive: true,
        }),
      ).catch(() => {
        // Telemetry failures must never surface to or delay the user.
      })
    } catch {
      // Ignore synchronous transport failures.
    }
  }

  function flush(): void {
    clearTimer()
    if (queue.length === 0) {
      return
    }
    const pending = queue
    queue = []
    for (let i = 0; i < pending.length; i += SERVER_MAX_BATCH) {
      sendChunk(pending.slice(i, i + SERVER_MAX_BATCH))
    }
  }

  function enqueue(item: ItemNavegacao): void {
    queue.push(item)
    if (queue.length >= maxBatchSize) {
      flush()
      return
    }
    if (timer === null) {
      timer = setTimeout(flush, flushIntervalMs)
    }
  }

  function onVisibilityChange(): void {
    if (typeof document !== 'undefined' && document.visibilityState === 'hidden') {
      flush()
    }
  }

  function onPageHide(): void {
    flush()
  }

  return {
    get sessaoId() {
      return sessionId
    },
    trackVisualizacaoEvento(eventoId: string) {
      if (!isUuid(eventoId)) {
        return
      }
      enqueue({
        eventoId,
        tipo: 'VISUALIZACAO_EVENTO',
        setorId: null,
        ocorridoEm: now().toISOString(),
      })
    },
    trackSelecaoAssento(eventoId: string, setorId: string) {
      if (!isUuid(eventoId) || !isUuid(setorId)) {
        return
      }
      enqueue({
        eventoId,
        tipo: 'SELECAO_ASSENTO',
        setorId,
        ocorridoEm: now().toISOString(),
      })
    },
    trackInicioCheckout(eventoId: string, setorId: string | null = null) {
      if (!isUuid(eventoId) || (setorId !== null && !isUuid(setorId))) {
        return
      }
      enqueue({
        eventoId,
        tipo: 'INICIO_CHECKOUT',
        setorId,
        ocorridoEm: now().toISOString(),
      })
    },
    setAccessTokenProvider(provider: () => string | null) {
      tokenProvider = provider
    },
    flush,
    attachLifecycleListeners() {
      if (typeof document !== 'undefined') {
        document.addEventListener('visibilitychange', onVisibilityChange)
      }
      if (typeof window !== 'undefined') {
        window.addEventListener('pagehide', onPageHide)
      }
    },
    detachLifecycleListeners() {
      if (typeof document !== 'undefined') {
        document.removeEventListener('visibilitychange', onVisibilityChange)
      }
      if (typeof window !== 'undefined') {
        window.removeEventListener('pagehide', onPageHide)
      }
    },
    reset() {
      clearTimer()
      queue = []
      tokenProvider = options.getAccessToken ?? (() => null)
      sessionId = resolveSessionId(storage)
    },
  }
}

export const telemetria = createTelemetriaTracker()
telemetria.attachLifecycleListeners()
