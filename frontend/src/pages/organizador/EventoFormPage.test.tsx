import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { ApiError, api } from '../../api/client'
import type { Evento } from '../../api/eventos'
import { ANA_ACCESS_TOKEN, createTestAuth } from '../../test/auth'
import { renderApp } from '../../test/render'

const HEADERS = { headers: { Authorization: `Bearer ${ANA_ACCESS_TOKEN}` } }

function evento(estado: Evento['estado'] = 'RASCUNHO', imagemUrl: string | null = null): Evento {
  return {
    id: 'ev-1',
    nome: 'Show',
    descricao: 'Descrição',
    categoria: 'MUSICA',
    dataHora: '2099-12-31T20:00:00Z',
    local: 'Arena',
    cidade: 'Porto Alegre',
    imagemUrl,
    aberturaVendasEm: '2026-01-01T00:00:00Z',
    estado,
    criadoEm: '2026-11-30T12:00:00Z',
  }
}

async function signedIn() {
  // The browser has a session cookie: the SPA restores the session on load.
  return createTestAuth({ session: true })
}

function fill(label: RegExp, value: string) {
  fireEvent.change(screen.getByLabelText(label), { target: { value } })
}

function fillForm(nome: string) {
  fill(/^Nome/, nome)
  fill(/^Descrição/, 'Uma descrição')
  fill(/^Categoria/, 'MUSICA')
  fill(/^Data e hora/, '2099-12-31T20:00')
  fill(/^Local/, 'Arena')
  fill(/^Cidade/, 'Porto Alegre')
  fill(/^Abertura das vendas/, '2026-01-01T10:00')
}

afterEach(() => {
  vi.restoreAllMocks()
})

describe('Event form (create)', () => {
  it('without a session shows the invitation and does not call the API', async () => {
    const request = vi.spyOn(api, 'request')

    renderApp('/organizador/eventos/novo')

    expect(await screen.findByRole('button', { name: 'Entrar' })).toBeInTheDocument()
    expect(request).not.toHaveBeenCalled()
  })

  it('posts the event with ISO dates and the token, then opens its page', async () => {
    const request = vi
      .spyOn(api, 'request')
      .mockResolvedValueOnce(evento())
      .mockResolvedValueOnce(evento())

    renderApp('/organizador/eventos/novo', await signedIn())
    await screen.findByLabelText(/^Nome/)
    fillForm('Show')
    fireEvent.click(screen.getByRole('button', { name: 'Salvar' }))

    await waitFor(() =>
      expect(request).toHaveBeenCalledWith(
        '/api/inventario/organizador/eventos',
        expect.objectContaining({
          method: 'POST',
          headers: HEADERS.headers,
          body: expect.objectContaining({
            nome: 'Show',
            dataHora: new Date('2099-12-31T20:00').toISOString(),
            aberturaVendasEm: new Date('2026-01-01T10:00').toISOString(),
          }),
        }),
      ),
    )
    expect(await screen.findByText('Estado:')).toBeInTheDocument()
    expect(request).toHaveBeenLastCalledWith('/api/inventario/organizador/eventos/ev-1', HEADERS)
  })

  it('a 400 marks the named field and keeps what was typed', async () => {
    vi.spyOn(api, 'request').mockRejectedValue(
      new ApiError(400, { codigo: 'EVENTO_INVALIDO', campos: ['nome'] }),
    )

    renderApp('/organizador/eventos/novo', await signedIn())
    await screen.findByLabelText(/^Nome/)
    fillForm('')
    fill(/^Cidade/, 'Canoas')
    fireEvent.click(screen.getByRole('button', { name: 'Salvar' }))

    expect(await screen.findByText(/Nome inválido/)).toBeInTheDocument()
    expect(screen.getByLabelText(/^Nome/)).toHaveAttribute('aria-invalid', 'true')
    expect(screen.getByLabelText(/^Cidade/)).toHaveValue('Canoas')
    expect(screen.getByText('Corrija os campos indicados.')).toBeInTheDocument()
  })
})

describe('Event page (edit and actions)', () => {
  it('shows a published event read-only, without the save button', async () => {
    vi.spyOn(api, 'request').mockResolvedValue(evento('PUBLICADO'))

    renderApp('/organizador/eventos/ev-1', await signedIn())

    expect(await screen.findByLabelText(/^Nome/)).toBeDisabled()
    expect(screen.queryByRole('button', { name: 'Salvar' })).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Encerrar' })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Publicar' })).not.toBeInTheDocument()
  })

  it('a refused publication lists the pending conditions and keeps the draft state', async () => {
    const request = vi.spyOn(api, 'request')
    request.mockResolvedValueOnce(evento())
    request.mockRejectedValueOnce(
      new ApiError(422, {
        codigo: 'PUBLICACAO_NEGADA',
        pendencias: ['SEM_MAPA', 'SEM_LOTE'],
      }),
    )

    renderApp('/organizador/eventos/ev-1', await signedIn())
    fireEvent.click(await screen.findByRole('button', { name: 'Publicar' }))

    expect(await screen.findByText(/Defina o mapa de assentos/)).toBeInTheDocument()
    expect(screen.getByText(/Crie ao menos um lote/)).toBeInTheDocument()
    expect(screen.getByText('Rascunho')).toBeInTheDocument()
    expect(request).toHaveBeenLastCalledWith('/api/inventario/organizador/eventos/ev-1/publicar', {
      method: 'POST',
      ...HEADERS,
    })
  })

  it('the state only changes after a successful publication', async () => {
    const request = vi.spyOn(api, 'request')
    request.mockResolvedValueOnce(evento())
    request.mockResolvedValueOnce(evento('PUBLICADO'))

    renderApp('/organizador/eventos/ev-1', await signedIn())
    fireEvent.click(await screen.findByRole('button', { name: 'Publicar' }))

    expect(await screen.findByText('Publicado')).toBeInTheDocument()
    expect(screen.getByLabelText(/^Nome/)).toBeDisabled()
  })

  it('cancelling asks for confirmation and does nothing when refused', async () => {
    const request = vi.spyOn(api, 'request').mockResolvedValue(evento())
    vi.spyOn(window, 'confirm').mockReturnValue(false)

    renderApp('/organizador/eventos/ev-1', await signedIn())
    fireEvent.click(await screen.findByRole('button', { name: 'Cancelar evento' }))

    expect(window.confirm).toHaveBeenCalled()
    expect(request).toHaveBeenCalledTimes(1) // only the initial load
  })

  it('confirmed cancellation calls the API and shows the new state', async () => {
    const request = vi.spyOn(api, 'request')
    request.mockResolvedValueOnce(evento())
    request.mockResolvedValueOnce(evento('CANCELADO'))
    vi.spyOn(window, 'confirm').mockReturnValue(true)

    renderApp('/organizador/eventos/ev-1', await signedIn())
    fireEvent.click(await screen.findByRole('button', { name: 'Cancelar evento' }))

    expect(await screen.findByText('Cancelado')).toBeInTheDocument()
    expect(request).toHaveBeenLastCalledWith('/api/inventario/organizador/eventos/ev-1/cancelar', {
      method: 'POST',
      ...HEADERS,
    })
  })

  it('uploads the chosen image as multipart and shows it', async () => {
    const request = vi.spyOn(api, 'request')
    request.mockResolvedValueOnce(evento())
    request.mockResolvedValueOnce(evento('RASCUNHO', '/api/inventario/imagens/a.png'))

    renderApp('/organizador/eventos/ev-1', await signedIn())
    const input = await screen.findByLabelText(/Enviar imagem/)
    const file = new File(['x'], 'foto.png', { type: 'image/png' })
    fireEvent.change(input, { target: { files: [file] } })

    expect(await screen.findByRole('img', { name: 'Imagem de Show' })).toBeInTheDocument()
    const [path, options] = request.mock.calls[1]
    expect(path).toBe('/api/inventario/organizador/eventos/ev-1/imagem')
    expect(options?.method).toBe('PUT')
    expect(options?.body).toBeInstanceOf(FormData)
    expect((options?.body as FormData).get('arquivo')).toBe(file)
  })

  it('an unsupported image shows the message', async () => {
    const request = vi.spyOn(api, 'request')
    request.mockResolvedValueOnce(evento())
    request.mockRejectedValueOnce(new ApiError(415, { codigo: 'IMAGEM_TIPO_NAO_SUPORTADO' }))

    renderApp('/organizador/eventos/ev-1', await signedIn())
    fireEvent.change(await screen.findByLabelText(/Enviar imagem/), {
      target: { files: [new File(['x'], 'a.txt')] },
    })

    expect(await screen.findByText('Envie uma imagem PNG, JPEG ou WebP.')).toBeInTheDocument()
  })

  it('a 404 says the event was not found', async () => {
    vi.spyOn(api, 'request').mockRejectedValue(new ApiError(404, undefined))

    renderApp('/organizador/eventos/ev-1', await signedIn())

    expect(await screen.findByText('Não foi possível carregar o evento.')).toBeInTheDocument()
    expect(
      within(screen.getByRole('main')).queryByRole('button', {
        name: 'Publicar',
      }),
    ).toBeNull()
  })
})
