import { fireEvent, screen, waitFor } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import type { Solicitacao } from '../api/organizadores'
import { authorizationOf, callsTo, createTestAuth } from '../test/auth'
import type { Call } from '../test/auth'
import { renderApp } from '../test/render'

const SOLICITACAO: Solicitacao = {
  id: '5b1d0f3e-1111-4000-8000-000000000001',
  razaoSocial: 'Produtora Sul Ltda',
  cnpj: '11222333000181',
  contato: '51 99999-0000',
  estado: 'PENDENTE',
  solicitadoEm: '2026-11-30T12:00:00Z',
  decididoEm: null,
  responsavel: { nome: 'Ana Souza', email: 'ana@example.com' },
}

function json(status: number, body: unknown) {
  return new Response(JSON.stringify(body), { status })
}

function bodyOf(call: Call) {
  return JSON.parse(String(call.init.body)) as Record<string, string>
}

async function fillForm() {
  fireEvent.change(await screen.findByLabelText('Razão social'), {
    target: { value: 'Produtora Sul Ltda' },
  })
  fireEvent.change(screen.getByLabelText('CNPJ'), { target: { value: '11.222.333/0001-81' } })
  fireEvent.change(screen.getByLabelText('Contato (e-mail ou telefone)'), {
    target: { value: '51 99999-0000' },
  })
  fireEvent.click(screen.getByRole('button', { name: 'Solicitar credenciamento' }))
}

describe('Credenciamento page', () => {
  it('without a session offers login and does not call the API', async () => {
    const { iam } = renderApp('/credenciamento')

    expect(await screen.findByRole('button', { name: 'Entrar' })).toBeInTheDocument()
    expect(callsTo(iam, 'GET', '/api/iam/organizadores/me')).toHaveLength(0)
  })

  it('without a request shows the form and sends it with the access token', async () => {
    const auth = createTestAuth({ session: true })
    auth.iam.routes['GET /api/iam/organizadores/me'] = () =>
      json(404, { codigo: 'SOLICITACAO_NAO_ENCONTRADA' })
    auth.iam.routes['POST /api/iam/organizadores'] = () => json(201, SOLICITACAO)

    renderApp('/credenciamento', auth)
    await fillForm()

    expect(await screen.findByText('Em análise')).toBeInTheDocument()
    expect(screen.getByText('11.222.333/0001-81')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Solicitar credenciamento' })).toBeNull()
    const [call] = callsTo(auth.iam, 'POST', '/api/iam/organizadores')
    expect(authorizationOf(call)).toBe(`Bearer ${auth.iam.issued[0]}`)
    expect(bodyOf(call)).toEqual({
      razaoSocial: 'Produtora Sul Ltda',
      cnpj: '11.222.333/0001-81',
      contato: '51 99999-0000',
    })
  })

  it('with an approved request shows the situation and no form', async () => {
    const auth = createTestAuth({ session: true })
    auth.iam.routes['GET /api/iam/organizadores/me'] = () =>
      json(200, { ...SOLICITACAO, estado: 'APROVADO', decididoEm: '2026-12-01T09:00:00Z' })

    renderApp('/credenciamento', auth)

    expect(await screen.findByText('Aprovada')).toBeInTheDocument()
    expect(screen.getByText('Produtora Sul Ltda')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Ir para Meus eventos' })).toHaveAttribute(
      'href',
      '/organizador/eventos',
    )
    expect(screen.queryByLabelText('CNPJ')).toBeNull()
  })

  it('with a suspended request says it cannot publish', async () => {
    const auth = createTestAuth({ session: true })
    auth.iam.routes['GET /api/iam/organizadores/me'] = () =>
      json(200, { ...SOLICITACAO, estado: 'SUSPENSO', decididoEm: '2026-12-01T09:00:00Z' })

    renderApp('/credenciamento', auth)

    expect(await screen.findByText('Suspensa')).toBeInTheDocument()
    expect(screen.getByText(/não pode publicar eventos/)).toBeInTheDocument()
  })

  it.each([
    [400, 'CNPJ_INVALIDO', 'CNPJ inválido. Confira os dígitos.'],
    [409, 'CNPJ_DUPLICADO', 'Este CNPJ já tem uma solicitação de credenciamento.'],
  ])('on %i %s shows the message and keeps the form filled', async (status, codigo, message) => {
    const auth = createTestAuth({ session: true })
    auth.iam.routes['GET /api/iam/organizadores/me'] = () => json(404, {})
    auth.iam.routes['POST /api/iam/organizadores'] = () => json(status, { codigo })

    renderApp('/credenciamento', auth)
    await fillForm()

    expect(await screen.findByRole('alert')).toHaveTextContent(message)
    expect(screen.getByLabelText('CNPJ')).toHaveValue('11.222.333/0001-81')
    expect(screen.getByLabelText('Razão social')).toHaveValue('Produtora Sul Ltda')
  })

  it('names the invalid fields', async () => {
    const auth = createTestAuth({ session: true })
    auth.iam.routes['GET /api/iam/organizadores/me'] = () => json(404, {})
    auth.iam.routes['POST /api/iam/organizadores'] = () =>
      json(400, { codigo: 'SOLICITACAO_INVALIDA', campos: ['razaoSocial', 'contato'] })

    renderApp('/credenciamento', auth)
    await fillForm()

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Confira os campos: Razão social, Contato.',
    )
  })

  it('when a request already exists, shows it', async () => {
    const auth = createTestAuth({ session: true })
    let existing = false
    auth.iam.routes['GET /api/iam/organizadores/me'] = () =>
      existing ? json(200, SOLICITACAO) : json(404, {})
    auth.iam.routes['POST /api/iam/organizadores'] = () => {
      existing = true
      return json(409, { codigo: 'SOLICITACAO_EXISTENTE' })
    }

    renderApp('/credenciamento', auth)
    await fillForm()

    expect(await screen.findByText('Em análise')).toBeInTheDocument()
  })

  it('shows an error when the request cannot be loaded', async () => {
    const auth = createTestAuth({ session: true })
    auth.iam.routes['GET /api/iam/organizadores/me'] = () => json(503, {})

    renderApp('/credenciamento', auth)

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Não foi possível carregar a sua solicitação.',
    )
  })
})

describe('Perfil page link', () => {
  it('links to the accreditation page', async () => {
    const auth = createTestAuth({ session: true })
    auth.iam.routes['GET /api/iam/me'] = () =>
      json(200, {
        id: 'u1',
        nome: 'Ana Souza',
        email: 'ana@example.com',
        estado: 'ATIVO',
        papeis: ['CLIENTE'],
        criadoEm: '2026-11-30T12:00:00Z',
      })

    renderApp('/perfil', auth)

    expect(
      await screen.findByRole('link', { name: 'Credenciamento de organizador' }),
    ).toHaveAttribute('href', '/credenciamento')
    await waitFor(() => expect(screen.getByText('ana@example.com')).toBeInTheDocument())
  })
})
