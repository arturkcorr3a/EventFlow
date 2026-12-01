import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createTelemetriaTracker } from './telemetria'

const EVENTO_ID = 'a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d'
const SETOR_ID = '9e0f1a2b-3c4d-4e5f-8a6b-7c8d9e0f1a2b'

describe('Telemetria SDK', () => {
  beforeEach(() => {
    vi.useFakeTimers()
  })

  afterEach(() => {
    vi.useRealTimers()
    vi.restoreAllMocks()
  })

  it('batches events and sends them in a single POST when the flush timer expires', () => {
    const fetchFn = vi.fn().mockResolvedValue(new Response(null, { status: 202 }))
    const tracker = createTelemetriaTracker({
      baseUrl: 'http://gateway.test',
      fetchFn,
      maxBatchSize: 10,
      flushIntervalMs: 2000,
      now: () => new Date('2026-12-01T15:00:00Z'),
      storage: null,
    })

    tracker.trackVisualizacaoEvento(EVENTO_ID)
    tracker.trackSelecaoAssento(EVENTO_ID, SETOR_ID)

    expect(fetchFn).not.toHaveBeenCalled()
    vi.advanceTimersByTime(2000)

    expect(fetchFn).toHaveBeenCalledTimes(1)
    const [url, init] = fetchFn.mock.calls[0] as [string, RequestInit]
    expect(url).toBe('http://gateway.test/api/telemetria/navegacao')
    expect(init.method).toBe('POST')
    expect(init.keepalive).toBe(true)
    expect(init.headers).toEqual({ 'Content-Type': 'application/json' })
    const body = JSON.parse(String(init.body)) as {
      sessaoId: string
      eventos: Array<{ eventoId: string; tipo: string; setorId: string | null }>
    }
    expect(body.sessaoId).toBe(tracker.sessaoId)
    expect(body.eventos).toHaveLength(2)
    expect(body.eventos[0]).toMatchObject({
      eventoId: EVENTO_ID,
      tipo: 'VISUALIZACAO_EVENTO',
      setorId: null,
    })
    expect(body.eventos[1]).toMatchObject({
      eventoId: EVENTO_ID,
      tipo: 'SELECAO_ASSENTO',
      setorId: SETOR_ID,
    })
  })

  it('flushes immediately when the batch reaches maxBatchSize', () => {
    const fetchFn = vi.fn().mockResolvedValue(new Response(null, { status: 202 }))
    const tracker = createTelemetriaTracker({
      baseUrl: 'http://gateway.test',
      fetchFn,
      maxBatchSize: 2,
      flushIntervalMs: 5000,
      storage: null,
    })

    tracker.trackVisualizacaoEvento(EVENTO_ID)
    expect(fetchFn).not.toHaveBeenCalled()

    tracker.trackInicioCheckout(EVENTO_ID)
    expect(fetchFn).toHaveBeenCalledTimes(1)
  })

  it('includes Authorization header only when an access token is available', () => {
    const fetchFn = vi.fn().mockResolvedValue(new Response(null, { status: 202 }))
    const tracker = createTelemetriaTracker({
      baseUrl: 'http://gateway.test',
      fetchFn,
      maxBatchSize: 1,
      storage: null,
    })
    tracker.setAccessTokenProvider(() => 'jwt-token-123')

    tracker.trackInicioCheckout(EVENTO_ID, SETOR_ID)

    const [, init] = fetchFn.mock.calls[0] as [string, RequestInit]
    expect(init.headers).toEqual({
      'Content-Type': 'application/json',
      Authorization: 'Bearer jwt-token-123',
    })
  })

  it('flushes pending events on visibilitychange (hidden) and pagehide with keepalive', () => {
    const fetchFn = vi.fn().mockResolvedValue(new Response(null, { status: 202 }))
    const tracker = createTelemetriaTracker({
      baseUrl: 'http://gateway.test',
      fetchFn,
      maxBatchSize: 10,
      flushIntervalMs: 10000,
      storage: null,
    })
    tracker.attachLifecycleListeners()

    tracker.trackVisualizacaoEvento(EVENTO_ID)
    Object.defineProperty(document, 'visibilityState', { value: 'hidden', configurable: true })
    document.dispatchEvent(new Event('visibilitychange'))
    expect(fetchFn).toHaveBeenCalledTimes(1)

    tracker.trackInicioCheckout(EVENTO_ID)
    window.dispatchEvent(new Event('pagehide'))
    expect(fetchFn).toHaveBeenCalledTimes(2)

    tracker.detachLifecycleListeners()
  })

  it('swallows network and HTTP errors silently without throwing', () => {
    const fetchFn = vi.fn().mockRejectedValue(new TypeError('Failed to fetch'))
    const tracker = createTelemetriaTracker({
      baseUrl: 'http://gateway.test',
      fetchFn,
      maxBatchSize: 1,
      storage: null,
    })

    expect(() => tracker.trackVisualizacaoEvento(EVENTO_ID)).not.toThrow()
    expect(fetchFn).toHaveBeenCalledTimes(1)
  })

  it('ignores non-UUID identifiers so malformed URLs do not poison batches', () => {
    const fetchFn = vi.fn().mockResolvedValue(new Response(null, { status: 202 }))
    const tracker = createTelemetriaTracker({
      baseUrl: 'http://gateway.test',
      fetchFn,
      maxBatchSize: 1,
      storage: null,
    })

    tracker.trackVisualizacaoEvento('not-a-uuid')
    tracker.trackSelecaoAssento(EVENTO_ID, 'not-a-uuid')
    tracker.flush()

    expect(fetchFn).not.toHaveBeenCalled()
  })
})
