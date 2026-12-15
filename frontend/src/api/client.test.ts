import { describe, expect, it, vi } from 'vitest'
import { ApiError, NetworkError, createHttpClient } from './client'

function jsonResponse(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  })
}

describe('HTTP client', () => {
  it('prefixes the path with the base URL and asks for JSON', async () => {
    const fetchFn = vi.fn().mockResolvedValue(jsonResponse(200, []))
    const client = createHttpClient('http://localhost:8080', fetchFn)

    await client.request('/api/inventario/eventos')

    const [url, init] = fetchFn.mock.calls[0]
    expect(url).toBe('http://localhost:8080/api/inventario/eventos')
    expect(init.method).toBe('GET')
    expect(init.headers).toMatchObject({ Accept: 'application/json' })
  })

  it('ignores a trailing slash in the base URL', async () => {
    const fetchFn = vi.fn().mockResolvedValue(jsonResponse(200, []))

    await createHttpClient('http://localhost:8080/', fetchFn).request('/api/iam/eu')

    expect(fetchFn.mock.calls[0][0]).toBe('http://localhost:8080/api/iam/eu')
  })

  it('sends the body as JSON with the extra headers', async () => {
    const fetchFn = vi.fn().mockResolvedValue(jsonResponse(201, {}))
    const client = createHttpClient('http://localhost:8080', fetchFn)

    await client.request('/api/checkout/pedidos', {
      method: 'POST',
      body: { reservaId: 'r-1' },
      headers: { 'Idempotency-Key': 'key-123', Authorization: 'Bearer t' },
    })

    const [, init] = fetchFn.mock.calls[0]
    expect(init.method).toBe('POST')
    expect(init.body).toBe('{"reservaId":"r-1"}')
    expect(init.headers).toMatchObject({
      'Content-Type': 'application/json',
      'Idempotency-Key': 'key-123',
      Authorization: 'Bearer t',
    })
  })

  it('sends cookies only when asked to', async () => {
    const fetchFn = vi.fn().mockImplementation(async () => jsonResponse(200, {}))
    const client = createHttpClient('http://gw', fetchFn)

    await client.request('/api/inventario/eventos')
    await client.request('/api/iam/sessao/renovacao', { method: 'POST', credentials: 'include' })

    expect(fetchFn.mock.calls[0][1]).not.toHaveProperty('credentials')
    expect(fetchFn.mock.calls[1][1].credentials).toBe('include')
  })

  it('returns the response body already parsed', async () => {
    const fetchFn = vi.fn().mockResolvedValue(jsonResponse(200, { id: 42, nome: 'Show' }))

    const evento = await createHttpClient('http://gw', fetchFn).request<{ id: number }>(
      '/api/inventario/eventos/42',
    )

    expect(evento).toEqual({ id: 42, nome: 'Show' })
  })

  it('throws ApiError with status and body when the response is not 2xx', async () => {
    const fetchFn = vi
      .fn()
      .mockResolvedValue(jsonResponse(409, { mensagem: 'Assento indisponível' }))

    const error = await createHttpClient('http://gw', fetchFn)
      .request('/api/inventario/reservas', { method: 'POST', body: {} })
      .catch((e: unknown) => e)

    expect(error).toBeInstanceOf(ApiError)
    expect(error).toMatchObject({ status: 409, body: { mensagem: 'Assento indisponível' } })
  })

  it('throws NetworkError, without status, when the request does not reach the gateway', async () => {
    const fetchFn = vi.fn().mockRejectedValue(new TypeError('Failed to fetch'))

    const error = await createHttpClient('http://gw', fetchFn)
      .request('/api/iam/eu')
      .catch((e: unknown) => e)

    expect(error).toBeInstanceOf(NetworkError)
    expect(error).not.toBeInstanceOf(ApiError)
    expect(error).not.toHaveProperty('status')
  })

  it('sends a FormData as multipart, without forcing a Content-Type', async () => {
    const fetchFn = vi.fn().mockResolvedValue(jsonResponse(200, {}))
    const form = new FormData()
    form.append('arquivo', new File(['x'], 'a.png', { type: 'image/png' }))

    await createHttpClient('http://localhost:8080', fetchFn).request('/api/inventario/x', {
      method: 'PUT',
      body: form,
      headers: { Authorization: 'Bearer t' },
    })

    const [, init] = fetchFn.mock.calls[0]
    expect(init.body).toBe(form)
    expect(init.headers).not.toHaveProperty('Content-Type')
    expect(init.headers).toMatchObject({ Authorization: 'Bearer t' })
  })
})
