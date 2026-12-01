import { fireEvent, screen, waitFor } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { ApiError, api } from '../../api/client'
import type { SetorDoMapa } from '../../api/mapa'
import { ANA_ACCESS_TOKEN, createTestAuth } from '../../test/auth'
import { renderApp } from '../../test/render'

const PISTA: SetorDoMapa = { id: 's1', nome: 'Pista', tipo: 'PISTA', capacidade: 500, filas: [] }
const PLATEIA: SetorDoMapa = {
  id: 's2',
  nome: 'Plateia',
  tipo: 'NUMERADO',
  capacidade: 8,
  filas: [
    { rotulo: 'A', assentos: 4 },
    { rotulo: 'B', assentos: 4 },
  ],
}
const URL = '/api/inventario/organizador/eventos/ev-1/mapa'

async function signedIn() {
  // The browser has a session cookie: the SPA restores the session on load.
  return createTestAuth({ session: true })
}

afterEach(() => {
  vi.restoreAllMocks()
})

describe('Seat map page', () => {
  it('without a session shows the invitation and does not call the API', async () => {
    const request = vi.spyOn(api, 'request')

    renderApp('/organizador/eventos/ev-1/mapa')

    expect(await screen.findByRole('button', { name: 'Entrar' })).toBeInTheDocument()
    expect(request).not.toHaveBeenCalled()
  })

  it('shows the loaded sectors with their capacity, a uniform grid as a grid', async () => {
    const request = vi.spyOn(api, 'request').mockResolvedValue({ setores: [PISTA, PLATEIA] })

    renderApp('/organizador/eventos/ev-1/mapa', await signedIn())

    expect(await screen.findByLabelText('Nome do setor 1')).toHaveValue('Pista')
    expect(screen.getByLabelText('Capacidade do setor 1')).toHaveValue(500)
    expect(screen.getByLabelText('Filas do setor 2')).toHaveValue(2)
    expect(screen.getByLabelText('Assentos por fila do setor 2')).toHaveValue(4)
    expect(screen.getByText('Assentos: 8')).toBeInTheDocument()
    expect(request).toHaveBeenCalledWith(URL, {
      headers: { Authorization: `Bearer ${ANA_ACCESS_TOKEN}` },
    })
  })

  it('adds a numbered sector by grid, shows the total and saves it', async () => {
    const request = vi.spyOn(api, 'request')
    request.mockResolvedValueOnce({ setores: [] })
    request.mockResolvedValueOnce({ setores: [PLATEIA] })

    renderApp('/organizador/eventos/ev-1/mapa', await signedIn())
    fireEvent.click(await screen.findByRole('button', { name: 'Adicionar setor' }))
    fireEvent.change(screen.getByLabelText('Nome do setor 1'), { target: { value: 'Plateia' } })
    fireEvent.change(screen.getByLabelText('Tipo do setor 1'), { target: { value: 'NUMERADO' } })
    fireEvent.change(screen.getByLabelText('Filas do setor 1'), { target: { value: '5' } })
    fireEvent.change(screen.getByLabelText('Assentos por fila do setor 1'), {
      target: { value: '10' },
    })
    expect(screen.getByText('Assentos: 50')).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: 'Salvar mapa' }))

    expect(await screen.findByText('Mapa salvo.')).toBeInTheDocument()
    expect(request).toHaveBeenLastCalledWith(URL, {
      method: 'PUT',
      body: {
        setores: [{ nome: 'Plateia', tipo: 'NUMERADO', grade: { filas: 5, assentosPorFila: 10 } }],
      },
      headers: { Authorization: `Bearer ${ANA_ACCESS_TOKEN}` },
    })
  })

  it('removes a sector', async () => {
    vi.spyOn(api, 'request').mockResolvedValue({ setores: [PISTA, PLATEIA] })

    renderApp('/organizador/eventos/ev-1/mapa', await signedIn())
    fireEvent.click(await screen.findByRole('button', { name: 'Remover setor 1' }))

    expect(screen.getByLabelText('Nome do setor 1')).toHaveValue('Plateia')
    expect(screen.queryByLabelText('Nome do setor 2')).not.toBeInTheDocument()
  })

  it('a 409 ASSENTO_EM_USO shows the message and the seats, keeping the edited sectors', async () => {
    const request = vi.spyOn(api, 'request')
    request.mockResolvedValueOnce({ setores: [PLATEIA] })
    request.mockRejectedValueOnce(
      new ApiError(409, { codigo: 'ASSENTO_EM_USO', assentos: ['Plateia/A-4'] }),
    )

    renderApp('/organizador/eventos/ev-1/mapa', await signedIn())
    fireEvent.change(await screen.findByLabelText('Assentos por fila do setor 1'), {
      target: { value: '2' },
    })
    fireEvent.click(screen.getByRole('button', { name: 'Salvar mapa' }))

    expect(
      await screen.findByText('Há assentos reservados ou vendidos que não podem ser removidos.'),
    ).toBeInTheDocument()
    expect(screen.getByText('Plateia/A-4')).toBeInTheDocument()
    expect(screen.getByLabelText('Assentos por fila do setor 1')).toHaveValue(2)
  })

  it('a 400 lists the problems', async () => {
    const request = vi.spyOn(api, 'request')
    request.mockResolvedValueOnce({ setores: [PISTA] })
    request.mockRejectedValueOnce(
      new ApiError(400, {
        codigo: 'MAPA_INVALIDO',
        problemas: ['Setor 1: a capacidade deve estar entre 1 e 100000.'],
      }),
    )

    renderApp('/organizador/eventos/ev-1/mapa', await signedIn())
    fireEvent.click(await screen.findByRole('button', { name: 'Salvar mapa' }))

    expect(await screen.findByText('O mapa tem problemas:')).toBeInTheDocument()
    expect(screen.getByText(/a capacidade deve estar entre/)).toBeInTheDocument()
  })

  it('imports a valid JSON into the editor, keeping explicit rows as they are', async () => {
    vi.spyOn(api, 'request').mockResolvedValue({ setores: [] })
    const json = JSON.stringify({
      setores: [
        { nome: 'Pista', tipo: 'PISTA', capacidade: 300 },
        { nome: 'Camarote', tipo: 'NUMERADO', filas: [{ rotulo: 'VIP1', assentos: 6 }] },
      ],
    })

    renderApp('/organizador/eventos/ev-1/mapa', await signedIn())
    fireEvent.change(await screen.findByLabelText('JSON do mapa'), { target: { value: json } })
    fireEvent.click(screen.getByRole('button', { name: 'Importar JSON' }))

    expect(screen.getByLabelText('Nome do setor 1')).toHaveValue('Pista')
    expect(screen.getByLabelText('Nome do setor 2')).toHaveValue('Camarote')
    expect(screen.getByText('1 filas descritas uma a uma')).toBeInTheDocument()
    expect(screen.getByText('Assentos: 6')).toBeInTheDocument()
  })

  it('malformed JSON shows the message and leaves the editor alone', async () => {
    vi.spyOn(api, 'request').mockResolvedValue({ setores: [PISTA] })

    renderApp('/organizador/eventos/ev-1/mapa', await signedIn())
    fireEvent.change(await screen.findByLabelText('JSON do mapa'), { target: { value: 'nada' } })
    fireEvent.click(screen.getByRole('button', { name: 'Importar JSON' }))

    expect(screen.getByText('O JSON informado não é válido.')).toBeInTheDocument()
    expect(screen.getByLabelText('Nome do setor 1')).toHaveValue('Pista')
    fireEvent.change(screen.getByLabelText('JSON do mapa'), { target: { value: '{"outra":1}' } })
    fireEvent.click(screen.getByRole('button', { name: 'Importar JSON' }))
    await waitFor(() =>
      expect(screen.getByText('O JSON informado não é válido.')).toBeInTheDocument(),
    )
  })

  it('a 403 on loading says the user is not an organizer', async () => {
    vi.spyOn(api, 'request').mockRejectedValue(new ApiError(403, undefined))

    renderApp('/organizador/eventos/ev-1/mapa', await signedIn())

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Você não tem permissão de Organizador.',
    )
  })
})
