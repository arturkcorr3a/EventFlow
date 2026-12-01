import { fireEvent, screen, waitFor } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { ApiError, api } from '../../api/client'
import type { Evento, Pagina } from '../../api/eventos'
import { ANA_ACCESS_TOKEN, createTestAuth } from '../../test/auth'
import { renderApp } from '../../test/render'

function evento(n: number, estado: Evento['estado'] = 'RASCUNHO'): Evento {
  return {
    id: `id-${n}`,
    nome: `Show ${n}`,
    descricao: 'd',
    categoria: 'MUSICA',
    dataHora: '2099-12-31T20:00:00Z',
    local: 'Arena',
    cidade: 'Porto Alegre',
    imagemUrl: null,
    aberturaVendasEm: '2026-01-01T00:00:00Z',
    estado,
    criadoEm: '2026-11-30T12:00:00Z',
  }
}

function pagina(itens: Evento[], page = 0, totalPages = 1): Pagina<Evento> {
  return { itens, total: itens.length, page, size: 10, totalPages }
}

async function signedIn() {
  // The browser has a session cookie: the SPA restores the session on load.
  return createTestAuth({ session: true })
}

afterEach(() => {
  vi.restoreAllMocks()
})

describe('Organizer events list', () => {
  it('without a session shows the invitation and does not call the API', async () => {
    const request = vi.spyOn(api, 'request')

    renderApp('/organizador/eventos')

    expect(await screen.findByRole('button', { name: 'Entrar' })).toBeInTheDocument()
    expect(request).not.toHaveBeenCalled()
  })

  it('lists the events with their state, calling the API with the token', async () => {
    const request = vi
      .spyOn(api, 'request')
      .mockResolvedValue(pagina([evento(1), evento(2, 'PUBLICADO')]))

    renderApp('/organizador/eventos', await signedIn())

    expect(await screen.findByRole('link', { name: 'Show 1' })).toHaveAttribute(
      'href',
      '/organizador/eventos/id-1',
    )
    expect(screen.getByRole('link', { name: 'Show 2' })).toBeInTheDocument()
    expect(screen.getByText('Rascunho')).toBeInTheDocument()
    expect(screen.getByText('Publicado')).toBeInTheDocument()
    expect(request).toHaveBeenCalledWith('/api/inventario/organizador/eventos?page=0&size=10', {
      headers: { Authorization: `Bearer ${ANA_ACCESS_TOKEN}` },
    })
    expect(screen.getByRole('link', { name: 'Novo evento' })).toHaveAttribute(
      'href',
      '/organizador/eventos/novo',
    )
  })

  it('shows the empty message with the new-event link', async () => {
    vi.spyOn(api, 'request').mockResolvedValue(pagina([]))

    renderApp('/organizador/eventos', await signedIn())

    expect(await screen.findByText(/ainda não tem eventos/)).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Novo evento' })).toBeInTheDocument()
  })

  it('a 403 says the user is not an organizer', async () => {
    vi.spyOn(api, 'request').mockRejectedValue(new ApiError(403, undefined))

    renderApp('/organizador/eventos', await signedIn())

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Você não tem permissão de Organizador.',
    )
  })

  it('another failure shows the generic message', async () => {
    vi.spyOn(api, 'request').mockRejectedValue(new ApiError(503, undefined))

    renderApp('/organizador/eventos', await signedIn())

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Não foi possível carregar os eventos.',
    )
  })

  it('pages through the results', async () => {
    const request = vi
      .spyOn(api, 'request')
      .mockResolvedValueOnce(pagina([evento(1)], 0, 2))
      .mockResolvedValueOnce(pagina([evento(2)], 1, 2))

    renderApp('/organizador/eventos', await signedIn())
    await screen.findByText('Página 1 de 2')
    expect(screen.getByRole('button', { name: 'Anterior' })).toBeDisabled()
    fireEvent.click(screen.getByRole('button', { name: 'Próxima' }))

    expect(await screen.findByRole('link', { name: 'Show 2' })).toBeInTheDocument()
    expect(request).toHaveBeenLastCalledWith(
      '/api/inventario/organizador/eventos?page=1&size=10',
      expect.anything(),
    )
    await waitFor(() => expect(screen.getByRole('button', { name: 'Próxima' })).toBeDisabled())
  })

  it('the header offers "Meus eventos" only with a session', async () => {
    vi.spyOn(api, 'request').mockResolvedValue(pagina([]))
    const first = renderApp('/')
    expect(screen.queryByRole('link', { name: 'Meus eventos' })).not.toBeInTheDocument()
    first.router.dispose()
  })
})
