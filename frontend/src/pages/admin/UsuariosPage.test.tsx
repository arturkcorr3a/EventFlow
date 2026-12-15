import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { Conta, PaginaContas } from '../../api/usuarios'
import { authorizationOf, callsTo, createTestAuth } from '../../test/auth'
import type { TestAuth } from '../../test/auth'
import { renderApp } from '../../test/render'

const LIST = 'GET /api/iam/admin/usuarios'

function conta(n: number, overrides: Partial<Conta> = {}): Conta {
  return {
    id: `id-${n}`,
    nome: `Pessoa ${n}`,
    email: `pessoa${n}@example.com`,
    estado: 'ATIVO',
    papeis: ['CLIENTE'],
    ...overrides,
  }
}

function pagina(itens: Conta[], page = 0, totalPages = 1): PaginaContas {
  return { itens, total: itens.length, page, size: 20, totalPages }
}

function json(status: number, body: unknown) {
  return new Response(JSON.stringify(body), { status })
}

function noContent() {
  return new Response(null, { status: 204 })
}

/** A signed-in browser; the paths given to the HTTP client keep the query, unlike the fake gateway's calls. */
function admin(): TestAuth {
  const auth = createTestAuth({ session: true })
  vi.spyOn(auth.http, 'request')
  return auth
}

/** Paths, with query, of the search calls made so far. */
function requestedUrls(auth: TestAuth): string[] {
  return vi
    .mocked(auth.http.request)
    .mock.calls.map(([path]) => path)
    .filter((path) => path.startsWith('/api/iam/admin/usuarios?'))
}

function row(name: string): HTMLElement {
  return screen.getByText(name).closest('tr') as HTMLElement
}

afterEach(() => {
  vi.restoreAllMocks()
})

describe('Admin users page', () => {
  it('without a session offers login and does not call the API', async () => {
    const { iam } = renderApp('/admin/usuarios')

    expect(await screen.findByRole('button', { name: 'Entrar' })).toBeInTheDocument()
    expect(callsTo(iam, 'GET', '/api/iam/admin/usuarios')).toHaveLength(0)
  })

  it('lists the accounts with their roles and situation, with the access token', async () => {
    const auth = admin()
    auth.iam.routes[LIST] = () =>
      json(
        200,
        pagina([
          conta(1),
          conta(2, { estado: 'BLOQUEADO', papeis: ['CLIENTE', 'OPERADOR', 'ADMIN'] }),
        ]),
      )

    renderApp('/admin/usuarios', auth)

    expect(await screen.findByText('Pessoa 1')).toBeInTheDocument()
    expect(within(row('Pessoa 1')).getByText('pessoa1@example.com')).toBeInTheDocument()
    expect(within(row('Pessoa 1')).getByText('Cliente')).toBeInTheDocument()
    expect(within(row('Pessoa 1')).getByText('Ativa')).toBeInTheDocument()
    expect(within(row('Pessoa 2')).getByText('Cliente, Operador, Admin')).toBeInTheDocument()
    expect(within(row('Pessoa 2')).getByText('Bloqueada')).toBeInTheDocument()
    const [call] = callsTo(auth.iam, 'GET', '/api/iam/admin/usuarios')
    expect(authorizationOf(call)).toBe(`Bearer ${auth.iam.issued[0]}`)
    expect(requestedUrls(auth)[0]).toBe('/api/iam/admin/usuarios?page=0&size=20')
  })

  it('searches by name from the first page', async () => {
    const auth = admin()
    auth.iam.routes[LIST] = () => json(200, pagina([conta(1)], 0, 3))

    renderApp('/admin/usuarios', auth)
    fireEvent.click(await screen.findByRole('button', { name: 'Próxima' }))
    await waitFor(() => expect(requestedUrls(auth).at(-1)).toContain('page=1'))
    fireEvent.change(screen.getByLabelText('Buscar por nome ou e-mail'), {
      target: { value: ' maria ' },
    })
    fireEvent.click(screen.getByRole('button', { name: 'Buscar' }))

    await waitFor(() =>
      expect(requestedUrls(auth).at(-1)).toBe('/api/iam/admin/usuarios?busca=maria&page=0&size=20'),
    )
  })

  it('goes to the next page with the same search', async () => {
    const auth = admin()
    auth.iam.routes[LIST] = () => json(200, pagina([conta(1)], 0, 2))

    renderApp('/admin/usuarios', auth)
    await screen.findByText('Pessoa 1')
    fireEvent.change(screen.getByLabelText('Buscar por nome ou e-mail'), {
      target: { value: 'ana@example.com' },
    })
    fireEvent.click(screen.getByRole('button', { name: 'Buscar' }))
    await waitFor(() => expect(requestedUrls(auth).at(-1)).toContain('busca=ana%40example.com'))
    fireEvent.click(await screen.findByRole('button', { name: 'Próxima' }))

    await waitFor(() =>
      expect(requestedUrls(auth).at(-1)).toBe(
        '/api/iam/admin/usuarios?busca=ana%40example.com&page=1&size=20',
      ),
    )
  })

  it('offers the actions that fit each account', async () => {
    const auth = admin()
    auth.iam.routes[LIST] = () =>
      json(
        200,
        pagina([
          conta(1, { papeis: ['CLIENTE', 'OPERADOR'], estado: 'BLOQUEADO' }),
          conta(2, { papeis: ['CLIENTE', 'ADMIN'] }),
        ]),
      )

    renderApp('/admin/usuarios', auth)
    await screen.findByText('Pessoa 1')
    const first = within(row('Pessoa 1'))
    const second = within(row('Pessoa 2'))

    expect(first.getByRole('button', { name: 'Remover Operador: Pessoa 1' })).toBeInTheDocument()
    expect(first.getByRole('button', { name: 'Tornar Admin: Pessoa 1' })).toBeInTheDocument()
    expect(first.getByRole('button', { name: 'Desbloquear: Pessoa 1' })).toBeInTheDocument()
    expect(first.queryByRole('button', { name: /Tornar Operador|Remover Admin|^Bloquear/ })).toBeNull()
    expect(second.getByRole('button', { name: 'Tornar Operador: Pessoa 2' })).toBeInTheDocument()
    expect(second.getByRole('button', { name: 'Remover Admin: Pessoa 2' })).toBeInTheDocument()
    expect(second.getByRole('button', { name: 'Bloquear: Pessoa 2' })).toBeInTheDocument()
  })

  it('gives the Operador role and reloads the list', async () => {
    const auth = admin()
    let granted = false
    auth.iam.routes[LIST] = () =>
      json(200, pagina([conta(1, { papeis: granted ? ['CLIENTE', 'OPERADOR'] : ['CLIENTE'] })]))
    auth.iam.routes['PUT /api/iam/admin/usuarios/id-1/papeis/OPERADOR'] = () => {
      granted = true
      return noContent()
    }

    renderApp('/admin/usuarios', auth)
    fireEvent.click(await screen.findByRole('button', { name: 'Tornar Operador: Pessoa 1' }))

    expect(
      await screen.findByRole('button', { name: 'Remover Operador: Pessoa 1' }),
    ).toBeInTheDocument()
    const [call] = callsTo(auth.iam, 'PUT', '/api/iam/admin/usuarios/id-1/papeis/OPERADOR')
    expect(authorizationOf(call)).toBe(`Bearer ${auth.iam.issued[0]}`)
    expect(callsTo(auth.iam, 'GET', '/api/iam/admin/usuarios')).toHaveLength(2)
  })

  it('takes the Admin role', async () => {
    const auth = admin()
    auth.iam.routes[LIST] = () => json(200, pagina([conta(1, { papeis: ['CLIENTE', 'ADMIN'] })]))
    auth.iam.routes['DELETE /api/iam/admin/usuarios/id-1/papeis/ADMIN'] = () => noContent()

    renderApp('/admin/usuarios', auth)
    fireEvent.click(await screen.findByRole('button', { name: 'Remover Admin: Pessoa 1' }))

    await waitFor(() =>
      expect(callsTo(auth.iam, 'GET', '/api/iam/admin/usuarios')).toHaveLength(2),
    )
    expect(callsTo(auth.iam, 'DELETE', '/api/iam/admin/usuarios/id-1/papeis/ADMIN')).toHaveLength(
      1,
    )
  })

  it('blocks and unblocks, reloading the list', async () => {
    const auth = admin()
    let blocked = false
    auth.iam.routes[LIST] = () =>
      json(200, pagina([conta(1, { estado: blocked ? 'BLOQUEADO' : 'ATIVO' })]))
    auth.iam.routes['POST /api/iam/admin/usuarios/id-1/bloquear'] = () => {
      blocked = true
      return noContent()
    }
    auth.iam.routes['POST /api/iam/admin/usuarios/id-1/desbloquear'] = () => {
      blocked = false
      return noContent()
    }

    renderApp('/admin/usuarios', auth)
    fireEvent.click(await screen.findByRole('button', { name: 'Bloquear: Pessoa 1' }))
    fireEvent.click(await screen.findByRole('button', { name: 'Desbloquear: Pessoa 1' }))

    expect(await screen.findByRole('button', { name: 'Bloquear: Pessoa 1' })).toBeInTheDocument()
    expect(callsTo(auth.iam, 'POST', '/api/iam/admin/usuarios/id-1/bloquear')).toHaveLength(1)
    expect(callsTo(auth.iam, 'POST', '/api/iam/admin/usuarios/id-1/desbloquear')).toHaveLength(1)
  })

  it.each([
    [409, 'PROPRIA_CONTA', 'Você não pode remover o próprio papel de Admin nem bloquear a própria conta.'],
    [503, 'PROVEDOR_INDISPONIVEL', 'O provedor de identidade está indisponível.'],
    [422, 'PAPEL_NAO_GERENCIAVEL', 'Só os papéis Operador e Admin'],
    [404, 'USUARIO_NAO_ENCONTRADO', 'não existe mais'],
    [500, undefined, 'Não foi possível alterar a conta de Pessoa 1.'],
  ])('on %i %s shows an error and keeps the list', async (status, codigo, message) => {
    const auth = admin()
    auth.iam.routes[LIST] = () => json(200, pagina([conta(1)]))
    auth.iam.routes['POST /api/iam/admin/usuarios/id-1/bloquear'] = () => json(status, { codigo })

    renderApp('/admin/usuarios', auth)
    fireEvent.click(await screen.findByRole('button', { name: 'Bloquear: Pessoa 1' }))

    expect(await screen.findByRole('alert')).toHaveTextContent(message)
    expect(screen.getByText('Pessoa 1')).toBeInTheDocument()
  })

  it('without the Admin role shows access denied and no actions', async () => {
    const auth = admin()
    auth.iam.routes[LIST] = () => json(403, {})

    renderApp('/admin/usuarios', auth)

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Acesso negado: esta página é exclusiva de administradores.',
    )
    expect(screen.queryByRole('button', { name: /Bloquear|Tornar|Remover/ })).toBeNull()
  })

  it('shows an error when the list cannot be loaded, and a notice when nothing matches', async () => {
    const auth = admin()
    let fail = true
    auth.iam.routes[LIST] = () => (fail ? json(503, {}) : json(200, pagina([])))

    renderApp('/admin/usuarios', auth)

    expect(await screen.findByRole('alert')).toHaveTextContent('Não foi possível carregar as contas.')
    fail = false
    fireEvent.click(screen.getByRole('button', { name: 'Buscar' }))
    expect(await screen.findByText('Nenhuma conta encontrada.')).toBeInTheDocument()
  })
})
