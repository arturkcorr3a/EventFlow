import { fireEvent, screen, waitFor } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { ApiError, api } from '../../api/client'
import type { Lote } from '../../api/lotes'
import { ANA_ACCESS_TOKEN, createTestAuth } from '../../test/auth'
import { renderApp } from '../../test/render'

const SETOR = { id: 's1', nome: 'Pista', tipo: 'PISTA', capacidade: 500, filas: [] }
const MAPA = { setores: [SETOR] }
const BASE = '/api/inventario/organizador/eventos/ev-1'
const AUTH = { headers: { Authorization: `Bearer ${ANA_ACCESS_TOKEN}` } }

function lote(nome: string, situacao: Lote['situacao'], disponivel = 100): Lote {
  return {
    id: `id-${nome}`,
    setorId: 's1',
    setorNome: 'Pista',
    nome,
    ordem: 1,
    preco: 50,
    quantidade: 100,
    quantidadeDisponivel: disponivel,
    inicioVenda: '2026-12-01T10:00:00Z',
    fimVenda: '2026-12-10T10:00:00Z',
    situacao,
  }
}

/** Answers each call by URL: lots, map and whatever the test adds. */
function serve(lotes: Lote[]) {
  return vi.spyOn(api, 'request').mockImplementation(async (path: string) => {
    if (path === `${BASE}/lotes`) {
      return { lotes } as never
    }
    if (path === `${BASE}/mapa`) {
      return MAPA as never
    }
    return undefined as never
  })
}

async function signedIn() {
  // The browser has a session cookie: the SPA restores the session on load.
  return createTestAuth({ session: true })
}

afterEach(() => {
  vi.restoreAllMocks()
})

describe('Lots page', () => {
  it('without a session shows the invitation and does not call the API', async () => {
    const request = vi.spyOn(api, 'request')

    renderApp('/organizador/eventos/ev-1/lotes')

    expect(await screen.findByRole('button', { name: 'Entrar' })).toBeInTheDocument()
    expect(request).not.toHaveBeenCalled()
  })

  it('lists the lots with the situation of each', async () => {
    serve([lote('1º lote', 'VIGENTE', 40), lote('2º lote', 'AGUARDANDO')])

    renderApp('/organizador/eventos/ev-1/lotes', await signedIn())

    expect(await screen.findByText('1º lote')).toBeInTheDocument()
    expect(screen.getByText('Em venda')).toBeInTheDocument()
    expect(screen.getByText('Aguardando')).toBeInTheDocument()
    expect(screen.getByText('60 / 40')).toBeInTheDocument()
    expect(screen.getAllByText(/R\$\s?50,00/)).toHaveLength(2)
  })

  it('shows the empty message', async () => {
    serve([])

    renderApp('/organizador/eventos/ev-1/lotes', await signedIn())

    expect(await screen.findByText('Este evento ainda não tem lotes.')).toBeInTheDocument()
  })

  it('creates a lot sending ISO dates and the price as a number, then reloads', async () => {
    const request = serve([])

    renderApp('/organizador/eventos/ev-1/lotes', await signedIn())
    fireEvent.change(await screen.findByLabelText('Nome do lote'), {
      target: { value: 'Pré-venda' },
    })
    fireEvent.change(screen.getByLabelText(/^Preço/), { target: { value: '49.9' } })
    fireEvent.change(screen.getByLabelText('Quantidade'), { target: { value: '200' } })
    fireEvent.change(screen.getByLabelText('Início da venda'), {
      target: { value: '2026-12-01T10:00' },
    })
    fireEvent.change(screen.getByLabelText('Fim da venda'), {
      target: { value: '2026-12-05T10:00' },
    })
    fireEvent.click(screen.getByRole('button', { name: 'Criar lote' }))

    await waitFor(() =>
      expect(request).toHaveBeenCalledWith(`${BASE}/lotes`, {
        method: 'POST',
        body: {
          setorId: 's1',
          nome: 'Pré-venda',
          preco: 49.9,
          quantidade: 200,
          inicioVenda: new Date('2026-12-01T10:00').toISOString(),
          fimVenda: new Date('2026-12-05T10:00').toISOString(),
        },
        ...AUTH,
      }),
    )
    await waitFor(() =>
      expect(request.mock.calls.filter(([p]) => p === `${BASE}/lotes`).length).toBeGreaterThan(2),
    )
  })

  it('a 409 CAPACIDADE_EXCEDIDA shows the message and keeps the form filled', async () => {
    serve([])
    renderApp('/organizador/eventos/ev-1/lotes', await signedIn())
    await screen.findByLabelText('Nome do lote')
    vi.spyOn(api, 'request').mockRejectedValueOnce(
      new ApiError(409, { codigo: 'CAPACIDADE_EXCEDIDA' }),
    )

    fireEvent.change(screen.getByLabelText('Nome do lote'), { target: { value: 'Grande' } })
    fireEvent.change(screen.getByLabelText('Quantidade'), { target: { value: '999' } })
    fireEvent.click(screen.getByRole('button', { name: 'Criar lote' }))

    expect(
      await screen.findByText('A soma dos lotes passa a capacidade do setor.'),
    ).toBeInTheDocument()
    expect(screen.getByLabelText('Nome do lote')).toHaveValue('Grande')
    expect(screen.getByLabelText('Quantidade')).toHaveValue(999)
  })

  it('a 400 lists the problems', async () => {
    serve([])
    renderApp('/organizador/eventos/ev-1/lotes', await signedIn())
    await screen.findByLabelText('Nome do lote')
    vi.spyOn(api, 'request').mockRejectedValueOnce(
      new ApiError(400, {
        codigo: 'LOTE_INVALIDO',
        problemas: ['O início da venda deve ser anterior ao fim.'],
      }),
    )

    fireEvent.click(screen.getByRole('button', { name: 'Criar lote' }))

    expect(await screen.findByText('O lote tem problemas:')).toBeInTheDocument()
    expect(screen.getByText('O início da venda deve ser anterior ao fim.')).toBeInTheDocument()
  })

  it('removes a lot only after confirmation', async () => {
    const request = serve([lote('1º lote', 'VIGENTE')])
    const confirm = vi.spyOn(window, 'confirm').mockReturnValueOnce(false).mockReturnValueOnce(true)

    renderApp('/organizador/eventos/ev-1/lotes', await signedIn())
    const button = await screen.findByRole('button', { name: 'Remover 1º lote' })
    fireEvent.click(button)
    expect(request.mock.calls.some(([, o]) => o?.method === 'DELETE')).toBe(false)
    fireEvent.click(button)

    await waitFor(() =>
      expect(request).toHaveBeenCalledWith(`${BASE}/lotes/id-1º lote`, {
        method: 'DELETE',
        ...AUTH,
      }),
    )
    expect(confirm).toHaveBeenCalledTimes(2)
  })

  it('a lot with sales cannot be removed and the page says why', async () => {
    serve([lote('1º lote', 'VIGENTE', 99)])
    vi.spyOn(window, 'confirm').mockReturnValue(true)
    renderApp('/organizador/eventos/ev-1/lotes', await signedIn())
    const button = await screen.findByRole('button', { name: 'Remover 1º lote' })
    vi.spyOn(api, 'request').mockRejectedValueOnce(new ApiError(409, { codigo: 'LOTE_COM_VENDAS' }))

    fireEvent.click(button)

    expect(
      await screen.findByText('O lote já tem reservas ou vendas e não pode ser alterado.'),
    ).toBeInTheDocument()
  })

  it('without a map it points to the map page instead of the form', async () => {
    vi.spyOn(api, 'request').mockImplementation(
      async (path: string) => (path.endsWith('/lotes') ? { lotes: [] } : { setores: [] }) as never,
    )

    renderApp('/organizador/eventos/ev-1/lotes', await signedIn())

    expect(await screen.findByText(/Defina o mapa de assentos antes/)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Criar lote' })).not.toBeInTheDocument()
  })

  it('a 403 says the user is not an organizer', async () => {
    vi.spyOn(api, 'request').mockRejectedValue(new ApiError(403, undefined))

    renderApp('/organizador/eventos/ev-1/lotes', await signedIn())

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Você não tem permissão de Organizador.',
    )
  })
})
