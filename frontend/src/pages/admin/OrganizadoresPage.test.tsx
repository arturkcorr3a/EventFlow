import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { PaginaSolicitacoes, Solicitacao } from '../../api/organizadores'
import { authorizationOf, callsTo, createTestAuth } from '../../test/auth'
import type { TestAuth } from '../../test/auth'
import { renderApp } from '../../test/render'

const LIST = 'GET /api/iam/admin/organizadores'

function solicitacao(n: number, estado: Solicitacao['estado'] = 'PENDENTE'): Solicitacao {
  return {
    id: `id-${n}`,
    razaoSocial: `Produtora ${n}`,
    cnpj: '11222333000181',
    contato: '51 99999-0000',
    estado,
    solicitadoEm: '2026-11-30T12:00:00Z',
    decididoEm: estado === 'PENDENTE' ? null : '2026-12-01T09:00:00Z',
    responsavel: { nome: `Pessoa ${n}`, email: `pessoa${n}@example.com` },
  }
}

function pagina(itens: Solicitacao[], page = 0, totalPages = 1): PaginaSolicitacoes {
  return { itens, total: itens.length, page, size: 20, totalPages }
}

function json(status: number, body: unknown) {
  return new Response(JSON.stringify(body), { status })
}

/** A signed-in browser; the paths given to the HTTP client keep the query, unlike the fake gateway's calls. */
function admin(): TestAuth {
  const auth = createTestAuth({ session: true })
  vi.spyOn(auth.http, 'request')
  return auth
}

/** Paths, with query, of the listing calls made so far. */
function requestedUrls(auth: TestAuth): string[] {
  return vi
    .mocked(auth.http.request)
    .mock.calls.map(([path]) => path)
    .filter((path) => path.startsWith('/api/iam/admin/organizadores?'))
}

afterEach(() => {
  vi.restoreAllMocks()
})

describe('Admin organizers page', () => {
  it('without a session offers login and does not call the API', async () => {
    const { iam } = renderApp('/admin/organizadores')

    expect(await screen.findByRole('button', { name: 'Entrar' })).toBeInTheDocument()
    expect(callsTo(iam, 'GET', '/api/iam/admin/organizadores')).toHaveLength(0)
  })

  it('lists the pending requests by default, with the access token', async () => {
    const auth = admin()
    auth.iam.routes[LIST] = () => json(200, pagina([solicitacao(1), solicitacao(2)]))

    renderApp('/admin/organizadores', auth)

    expect(await screen.findByText('Produtora 1')).toBeInTheDocument()
    expect(screen.getByText('Produtora 2')).toBeInTheDocument()
    expect(screen.getAllByText('11.222.333/0001-81')).toHaveLength(2)
    expect(screen.getByText('Pessoa 1', { exact: false })).toBeInTheDocument()
    const [call] = callsTo(auth.iam, 'GET', '/api/iam/admin/organizadores')
    expect(authorizationOf(call)).toBe(`Bearer ${auth.iam.issued[0]}`)
    expect(requestedUrls(auth)[0]).toContain('estado=PENDENTE')
  })

  it('filters by state', async () => {
    const auth = admin()
    auth.iam.routes[LIST] = () => json(200, pagina([solicitacao(1, 'SUSPENSO')]))

    renderApp('/admin/organizadores', auth)
    await screen.findByText('Produtora 1')
    fireEvent.change(screen.getByLabelText('Situação'), { target: { value: 'SUSPENSO' } })

    await waitFor(() => expect(requestedUrls(auth).at(-1)).toContain('estado=SUSPENSO'))
    fireEvent.change(screen.getByLabelText('Situação'), { target: { value: '' } })
    await waitFor(() => expect(requestedUrls(auth).at(-1)).not.toContain('estado='))
  })

  it('approves and reloads the list', async () => {
    const auth = admin()
    let approved = false
    auth.iam.routes[LIST] = () => json(200, pagina(approved ? [] : [solicitacao(1)]))
    auth.iam.routes['POST /api/iam/admin/organizadores/id-1/aprovar'] = () => {
      approved = true
      return json(200, solicitacao(1, 'APROVADO'))
    }

    renderApp('/admin/organizadores', auth)
    fireEvent.click(await screen.findByRole('button', { name: 'Aprovar Produtora 1' }))

    expect(await screen.findByText('Nenhuma solicitação nesta situação.')).toBeInTheDocument()
    const [call] = callsTo(auth.iam, 'POST', '/api/iam/admin/organizadores/id-1/aprovar')
    expect(authorizationOf(call)).toBe(`Bearer ${auth.iam.issued[0]}`)
    expect(callsTo(auth.iam, 'GET', '/api/iam/admin/organizadores')).toHaveLength(2)
  })

  it('offers the actions allowed in each state', async () => {
    const auth = admin()
    auth.iam.routes[LIST] = () =>
      json(200, pagina([solicitacao(1, 'APROVADO'), solicitacao(2, 'SUSPENSO')]))

    renderApp('/admin/organizadores', auth)
    const approvedRow = (await screen.findByText('Produtora 1')).closest('tr') as HTMLElement
    const suspendedRow = screen.getByText('Produtora 2').closest('tr') as HTMLElement

    expect(within(approvedRow).queryByRole('button', { name: /Aprovar/ })).toBeNull()
    expect(within(approvedRow).getByRole('button', { name: /Suspender/ })).toBeInTheDocument()
    expect(within(suspendedRow).getByRole('button', { name: /Aprovar/ })).toBeInTheDocument()
    expect(within(suspendedRow).queryByRole('button', { name: /Suspender/ })).toBeNull()
  })

  it('suspends and reloads the list', async () => {
    const auth = admin()
    auth.iam.routes[LIST] = () => json(200, pagina([solicitacao(1, 'APROVADO')]))
    auth.iam.routes['POST /api/iam/admin/organizadores/id-1/suspender'] = () =>
      json(200, solicitacao(1, 'SUSPENSO'))

    renderApp('/admin/organizadores', auth)
    fireEvent.click(await screen.findByRole('button', { name: 'Suspender Produtora 1' }))

    await waitFor(() =>
      expect(callsTo(auth.iam, 'GET', '/api/iam/admin/organizadores')).toHaveLength(2),
    )
    expect(callsTo(auth.iam, 'POST', '/api/iam/admin/organizadores/id-1/suspender')).toHaveLength(1)
  })

  it('without the Admin role shows access denied and no actions', async () => {
    const auth = admin()
    auth.iam.routes[LIST] = () => json(403, {})

    renderApp('/admin/organizadores', auth)

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Acesso negado: esta página é exclusiva de administradores.',
    )
    expect(screen.queryByRole('button', { name: /Aprovar|Suspender/ })).toBeNull()
  })

  it.each([
    [503, 'PROVEDOR_INDISPONIVEL', 'O provedor de identidade está indisponível.'],
    [409, 'TRANSICAO_INVALIDA', 'já foi decidida por outra pessoa'],
  ])('on %i %s shows an error and keeps the list', async (status, codigo, message) => {
    const auth = admin()
    auth.iam.routes[LIST] = () => json(200, pagina([solicitacao(1)]))
    auth.iam.routes['POST /api/iam/admin/organizadores/id-1/aprovar'] = () =>
      json(status, { codigo })

    renderApp('/admin/organizadores', auth)
    fireEvent.click(await screen.findByRole('button', { name: 'Aprovar Produtora 1' }))

    expect(await screen.findByRole('alert')).toHaveTextContent(message)
    expect(screen.getByText('Produtora 1')).toBeInTheDocument()
  })

  it('shows an error when the list cannot be loaded', async () => {
    const auth = admin()
    auth.iam.routes[LIST] = () => json(500, {})

    renderApp('/admin/organizadores', auth)

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Não foi possível carregar as solicitações.',
    )
  })
})
