import { act, fireEvent, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { authorizationOf, callsTo, createTestAuth } from '../test/auth'
import type { TestAuth } from '../test/auth'
import { renderApp } from '../test/render'
import type { Reserva } from './ReservaPage'

const NOW = Date.parse('2026-12-01T12:00:00Z')
const PATH = '/api/inventario/reservas/r-1'

function reserva(overrides: Partial<Reserva> = {}): Reserva {
  return {
    id: 'r-1',
    eventoId: 'e-1',
    estado: 'ATIVA',
    criadaEm: '2026-12-01T11:50:55Z',
    // 9 minutes and 5 seconds after NOW
    expiraEm: '2026-12-01T12:09:05Z',
    encerradaEm: null,
    valorTotal: 340,
    itens: [
      { setorId: 's-1', loteId: 'l-1', assentoId: 'a-1', precoUnitario: 250 },
      { setorId: 's-2', loteId: 'l-2', assentoId: null, precoUnitario: 90 },
    ],
    ...overrides,
  }
}

function json(status: number, body: unknown) {
  return new Response(JSON.stringify(body), { status })
}

/** A signed-in customer whose gateway answers the reservation with `body`. */
function openAsCliente(body: Reserva): TestAuth {
  const auth = createTestAuth({ session: true })
  // Valid for an hour, so that advancing the clock 9 minutes does not end the session.
  auth.iam.nextExpiresIn = [3600]
  auth.iam.routes[`GET ${PATH}`] = () => json(200, body)
  renderApp('/reservas/r-1', auth)
  return auth
}

beforeEach(() => {
  // Only the clock and the interval are fake: Testing Library waits with real timeouts.
  vi.useFakeTimers({ toFake: ['Date', 'setInterval', 'clearInterval'] })
  vi.setSystemTime(NOW)
})

afterEach(() => {
  vi.useRealTimers()
  vi.restoreAllMocks()
})

describe('Reserva page', () => {
  it('fetches the reservation with the access token and shows the time left', async () => {
    const auth = openAsCliente(reserva())

    expect(await screen.findByRole('timer')).toHaveTextContent('09:05')
    expect(screen.getByText('2')).toBeInTheDocument()
    expect(screen.getByText(/R\$\s*340,00/)).toBeInTheDocument()
    const [call] = callsTo(auth.iam, 'GET', PATH)
    expect(authorizationOf(call)).toBe(`Bearer ${auth.iam.issued.at(-1)}`)
  })

  it('counts down every second', async () => {
    openAsCliente(reserva())
    await screen.findByRole('timer')

    act(() => vi.advanceTimersByTime(1000))

    expect(screen.getByRole('timer')).toHaveTextContent('09:04')
  })

  it('shows the reservation as expired when the time runs out', async () => {
    openAsCliente(reserva())
    await screen.findByRole('timer')

    act(() => vi.advanceTimersByTime((9 * 60 + 5) * 1000))

    expect(screen.getByRole('status')).toHaveTextContent(
      'Reserva expirada. Os lugares voltaram à venda.',
    )
    expect(screen.queryByRole('timer')).not.toBeInTheDocument()
  })

  it('shows an expired reservation without a countdown', async () => {
    openAsCliente(
      reserva({
        estado: 'EXPIRADA',
        encerradaEm: '2026-12-01T11:59:00Z',
        expiraEm: '2026-12-01T11:59:00Z',
      }),
    )

    expect(await screen.findByRole('status')).toHaveTextContent('Reserva expirada.')
    expect(screen.queryByRole('timer')).not.toBeInTheDocument()
  })

  it('without a session, offers login and does not call the API', async () => {
    // The OIDC redirect runs on real timers.
    vi.useRealTimers()
    const { redirects, iam } = renderApp('/reservas/r-1')

    fireEvent.click(await screen.findByRole('button', { name: 'Entrar' }))

    await waitFor(() => expect(redirects).toHaveLength(1))
    expect(callsTo(iam, 'GET', PATH)).toHaveLength(0)
  })

  it('shows an error when the reservation cannot be loaded', async () => {
    const auth = createTestAuth({ session: true })
    auth.iam.routes[`GET ${PATH}`] = () => json(403, { codigo: 'RESERVA_DE_OUTRO_USUARIO' })

    renderApp('/reservas/r-1', auth)

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Não foi possível carregar a reserva.',
    )
  })

  describe('giving the reservation up (US-25)', () => {
    it('cancels with the access token and shows the places back on sale', async () => {
      const request = await openAsCliente(reserva())
      const button = await screen.findByRole('button', { name: 'Desistir da reserva' })
      request.mockResolvedValueOnce(
        reserva({ estado: 'CANCELADA', encerradaEm: '2026-12-01T12:00:00Z' }),
      )

      fireEvent.click(button)

      expect(await screen.findByRole('status')).toHaveTextContent(
        'Reserva cancelada. Os lugares voltaram à venda.',
      )
      expect(request).toHaveBeenLastCalledWith('/api/inventario/reservas/r-1/cancelamento', {
        method: 'POST',
        headers: { Authorization: 'Bearer access-token-of-ana' },
      })
      expect(screen.queryByRole('timer')).not.toBeInTheDocument()
      expect(screen.queryByRole('button', { name: 'Desistir da reserva' })).not.toBeInTheDocument()
    })

    it('shows an error and keeps the reservation when the cancellation fails', async () => {
      const request = await openAsCliente(reserva())
      const button = await screen.findByRole('button', { name: 'Desistir da reserva' })
      request.mockRejectedValueOnce(new ApiError(409, undefined))

      fireEvent.click(button)

      expect(await screen.findByRole('alert')).toHaveTextContent(
        'Não foi possível cancelar a reserva.',
      )
      expect(screen.getByRole('timer')).toBeInTheDocument()
    })

    it('offers no button for a closed reservation or when the time runs out', async () => {
      await openAsCliente(reserva({ estado: 'CANCELADA', encerradaEm: '2026-12-01T11:59:00Z' }))

      expect(await screen.findByRole('status')).toHaveTextContent('Reserva cancelada.')
      expect(screen.queryByRole('button', { name: 'Desistir da reserva' })).not.toBeInTheDocument()
    })

    it('removes the button when the deadline is reached on screen', async () => {
      await openAsCliente(reserva())
      await screen.findByRole('button', { name: 'Desistir da reserva' })

      act(() => vi.advanceTimersByTime((9 * 60 + 5) * 1000))

      expect(screen.queryByRole('button', { name: 'Desistir da reserva' })).not.toBeInTheDocument()
    })
  })
})
