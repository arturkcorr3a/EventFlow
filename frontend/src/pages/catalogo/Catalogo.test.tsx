import { fireEvent, screen, waitFor } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { ApiError, api } from '../../api/client'
import type { DetalheEvento, EventoPublico } from '../../api/catalogo'
import type { Pagina } from '../../api/eventos'
import { telemetria } from '../../api/telemetria'
import { renderApp } from '../../test/render'

function evento(n: number): EventoPublico {
  return {
    id: `id-${n}`,
    nome: `Show ${n}`,
    descricao: 'Uma descrição',
    categoria: 'MUSICA',
    dataHora: '2099-12-31T20:00:00Z',
    local: 'Arena',
    cidade: 'Porto Alegre',
    imagemUrl: null,
    aberturaVendasEm: '2026-01-01T00:00:00Z',
  }
}

function pagina(itens: EventoPublico[], page = 0, totalPages = 1): Pagina<EventoPublico> {
  return { itens, total: itens.length, page, size: 12, totalPages }
}

afterEach(() => {
  vi.restoreAllMocks()
})

describe('Catalog page', () => {
  it('lists the events with a link to each, without sending a token', async () => {
    const request = vi.spyOn(api, 'request').mockResolvedValue(pagina([evento(1), evento(2)]))

    renderApp('/')

    expect(await screen.findByRole('link', { name: 'Show 1' })).toHaveAttribute(
      'href',
      '/eventos/id-1',
    )
    expect(screen.getByRole('link', { name: 'Show 2' })).toBeInTheDocument()
    expect(request).toHaveBeenCalledWith('/api/inventario/catalogo/eventos?page=0&size=12')
  })

  it('searches and filters, asking the API with the filled filters only', async () => {
    const request = vi.spyOn(api, 'request').mockResolvedValue(pagina([evento(1)]))

    renderApp('/')
    fireEvent.change(await screen.findByLabelText('Buscar por nome'), { target: { value: 'rock' } })
    fireEvent.change(screen.getByLabelText('Cidade'), { target: { value: 'Canoas' } })
    fireEvent.click(screen.getByRole('button', { name: 'Buscar' }))

    await waitFor(() =>
      expect(request).toHaveBeenLastCalledWith(
        '/api/inventario/catalogo/eventos?q=rock&cidade=Canoas&page=0&size=12',
      ),
    )
  })

  it('sends the period as instants', async () => {
    const request = vi.spyOn(api, 'request').mockResolvedValue(pagina([]))

    renderApp('/')
    fireEvent.change(await screen.findByLabelText('De'), { target: { value: '2099-05-01' } })
    fireEvent.click(screen.getByRole('button', { name: 'Buscar' }))

    await waitFor(() => {
      const url = String(request.mock.calls.at(-1)?.[0])
      expect(url).toContain(`de=${encodeURIComponent(new Date('2099-05-01').toISOString())}`)
    })
  })

  it('shows the empty message', async () => {
    vi.spyOn(api, 'request').mockResolvedValue(pagina([]))

    renderApp('/')

    expect(await screen.findByText('Nenhum evento encontrado.')).toBeInTheDocument()
  })

  it('shows the error message', async () => {
    vi.spyOn(api, 'request').mockRejectedValue(new ApiError(503, undefined))

    renderApp('/')

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Não foi possível carregar o catálogo.',
    )
  })

  it('pages through the results', async () => {
    const request = vi
      .spyOn(api, 'request')
      .mockResolvedValueOnce(pagina([evento(1)], 0, 2))
      .mockResolvedValueOnce(pagina([evento(2)], 1, 2))

    renderApp('/')
    await screen.findByText('Página 1 de 2')
    fireEvent.click(screen.getByRole('button', { name: 'Próxima' }))

    expect(await screen.findByRole('link', { name: 'Show 2' })).toBeInTheDocument()
    expect(request).toHaveBeenLastCalledWith('/api/inventario/catalogo/eventos?page=1&size=12')
  })
})

describe('Event page', () => {
  const detalhe: DetalheEvento = {
    evento: evento(1),
    setores: [
      {
        id: 's1',
        nome: 'Pista',
        tipo: 'PISTA',
        capacidade: 500,
        assentosLivres: null,
        loteVigente: {
          id: 'l1',
          nome: '1º lote',
          preco: 50,
          quantidadeDisponivel: 80,
          inicioVenda: '2026-12-01T00:00:00Z',
          fimVenda: '2026-12-31T00:00:00Z',
        },
        disponivel: true,
      },
      {
        id: 's2',
        nome: 'Camarote',
        tipo: 'NUMERADO',
        capacidade: 10,
        assentosLivres: 4,
        loteVigente: null,
        disponivel: false,
      },
    ],
  }

  it('shows the event and each sector with price and availability', async () => {
    const request = vi.spyOn(api, 'request').mockResolvedValue(detalhe)

    renderApp('/eventos/id-1')

    expect(await screen.findByRole('heading', { level: 1, name: 'Show 1' })).toBeInTheDocument()
    expect(request).toHaveBeenCalledWith('/api/inventario/catalogo/eventos/id-1')
    expect(screen.getByText(/R\$\s?50,00/)).toBeInTheDocument()
    expect(screen.getByText(/80 ingressos/)).toBeInTheDocument()
    expect(screen.getByText(/Disponível/)).toBeInTheDocument()
    expect(screen.getByText(/Indisponível/)).toBeInTheDocument()
  })

  it('says when the event is not found', async () => {
    vi.spyOn(api, 'request').mockRejectedValue(new ApiError(404, undefined))

    renderApp('/eventos/id-9')

    expect(await screen.findByRole('alert')).toHaveTextContent('Evento não encontrado.')
  })

  it('tracks VISUALIZACAO_EVENTO once the event page loads', async () => {
    const uuid = 'a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d'
    const trackSpy = vi.spyOn(telemetria, 'trackVisualizacaoEvento')
    vi.spyOn(api, 'request').mockResolvedValue({
      ...detalhe,
      evento: { ...detalhe.evento, id: uuid },
    })

    renderApp(`/eventos/${uuid}`)

    expect(await screen.findByRole('heading', { level: 1, name: 'Show 1' })).toBeInTheDocument()
    expect(trackSpy).toHaveBeenCalledWith(uuid)
  })
})
