import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { auditoriaPath, resumoDetalhes } from '../../api/auditoria'
import type { PaginaAuditoria, RegistroAuditoria } from '../../api/auditoria'
import type { TestAuth } from '../../test/auth'
import { authorizationOf, callsTo, createTestAuth } from '../../test/auth'
import { renderApp } from '../../test/render'

const PATH = '/api/iam/admin/auditoria'

function registro(n: number, overrides: Partial<RegistroAuditoria> = {}): RegistroAuditoria {
  return {
    id: `id-${n}`,
    tipo: 'LOGIN',
    ocorridoEm: '2026-11-30T15:04:05Z',
    ip: '172.17.0.1',
    usuarioId: null,
    keycloakId: 'cc0b9a62-dd53-48b6-b454-850e9845af27',
    email: `ana${n}@example.com`,
    detalhes: { cliente: 'eventflow-spa' },
    ...overrides,
  }
}

function pagina(itens: RegistroAuditoria[], page = 0, totalPages = 1): PaginaAuditoria {
  return { itens, total: itens.length, page, size: 20, totalPages }
}

function json(status: number, body: unknown) {
  return new Response(JSON.stringify(body), { status })
}

/** A signed-in browser whose API calls are recorded with their query strings. */
function signedIn(answer: (path: string) => Response): { auth: TestAuth; paths: string[] } {
  const auth = createTestAuth({ session: true })
  const paths: string[] = []
  const http = auth.http
  auth.http = {
    request: (path, options) => {
      if (path.startsWith(PATH)) {
        paths.push(path)
      }
      return http.request(path, options)
    },
  }
  auth.iam.routes[`GET ${PATH}`] = () => answer(paths[paths.length - 1])
  return { auth, paths }
}

function query(path: string): URLSearchParams {
  return new URLSearchParams(path.split('?')[1])
}

describe('Credential audit page', () => {
  it('without a session offers login and does not call the API', async () => {
    const { iam } = renderApp('/admin/auditoria')

    expect(await screen.findByRole('button', { name: 'Entrar' })).toBeInTheDocument()
    expect(callsTo(iam, 'GET', PATH)).toHaveLength(0)
  })

  it('loads the latest records with the access token and shows the types in Portuguese', async () => {
    const { auth, paths } = signedIn(() =>
      json(
        200,
        pagina([
          registro(1),
          registro(2, {
            tipo: 'FALHA_LOGIN',
            keycloakId: null,
            email: 'ninguem@example.com',
            detalhes: { email: 'ninguem@example.com', erro: 'user_not_found' },
          }),
          registro(3, {
            tipo: 'ALTERACAO_PAPEL',
            ip: null,
            detalhes: { operacao: 'ATRIBUICAO', papeis: ['ORGANIZADOR'] },
          }),
        ]),
      ),
    )

    renderApp('/admin/auditoria', auth)

    const table = await screen.findByRole('table')
    const rows = within(table).getAllByRole('row')
    expect(rows).toHaveLength(4)
    expect(within(rows[1]).getByText('Login')).toBeInTheDocument()
    expect(within(rows[1]).getByText('ana1@example.com')).toBeInTheDocument()
    expect(within(rows[1]).getByText('172.17.0.1')).toBeInTheDocument()
    expect(
      within(rows[1]).getByText(new Date('2026-11-30T15:04:05Z').toLocaleString('pt-BR')),
    ).toBeInTheDocument()
    expect(within(rows[2]).getByText('Falha de login')).toBeInTheDocument()
    expect(within(rows[2]).getByText('E-mail sem conta')).toBeInTheDocument()
    expect(within(rows[3]).getByText('Alteração de papel')).toBeInTheDocument()
    expect(within(rows[3]).getByText('Atribuído: ORGANIZADOR')).toBeInTheDocument()
    expect(screen.getByText('3 registros')).toBeInTheDocument()

    expect(query(paths[0]).get('page')).toBe('0')
    expect(query(paths[0]).has('usuario')).toBe(false)
    const [call] = callsTo(auth.iam, 'GET', PATH)
    expect(authorizationOf(call)).toBe(`Bearer ${auth.iam.issued[0]}`)
  })

  it('applies user, type and period and goes back to the first page', async () => {
    const { auth, paths } = signedIn((path) =>
      json(200, pagina([registro(Number(query(path).get('page')))], 0, 3)),
    )
    renderApp('/admin/auditoria', auth)
    fireEvent.click(await screen.findByRole('button', { name: 'Próxima' }))
    await waitFor(() => expect(paths).toHaveLength(2))

    fireEvent.change(screen.getByLabelText('Usuário'), { target: { value: ' ana@example.com ' } })
    fireEvent.change(screen.getByLabelText('Tipo'), { target: { value: 'BLOQUEIO' } })
    fireEvent.change(screen.getByLabelText('De'), { target: { value: '2026-11-01' } })
    fireEvent.change(screen.getByLabelText('Até'), { target: { value: '2026-11-30' } })
    fireEvent.click(screen.getByRole('button', { name: 'Filtrar' }))

    await waitFor(() => expect(paths).toHaveLength(3))
    const params = query(paths[2])
    expect(params.get('usuario')).toBe('ana@example.com')
    expect(params.get('tipo')).toBe('BLOQUEIO')
    expect(params.get('de')).toBe(new Date('2026-11-01T00:00:00').toISOString())
    // The last day is included: the search ends at the start of the next one.
    expect(params.get('ate')).toBe(new Date('2026-12-01T00:00:00').toISOString())
    expect(params.get('page')).toBe('0')
  })

  it('asks for the next page with the same filters', async () => {
    const { auth, paths } = signedIn((path) => {
      const page = Number(query(path).get('page'))
      return json(200, pagina([registro(page)], page, 2))
    })
    renderApp('/admin/auditoria', auth)
    await screen.findByText('Página 1 de 2')
    fireEvent.change(screen.getByLabelText('Tipo'), { target: { value: 'LOGOUT' } })
    fireEvent.click(screen.getByRole('button', { name: 'Filtrar' }))
    await waitFor(() => expect(paths).toHaveLength(2))

    fireEvent.click(await screen.findByRole('button', { name: 'Próxima' }))

    expect(await screen.findByText('Página 2 de 2')).toBeInTheDocument()
    const params = query(paths[2])
    expect(params.get('page')).toBe('1')
    expect(params.get('tipo')).toBe('LOGOUT')
    expect(screen.getByRole('button', { name: 'Próxima' })).toBeDisabled()
  })

  it('tells a user without the Admin role that access is restricted', async () => {
    const { auth } = signedIn(() => json(403, {}))

    renderApp('/admin/auditoria', auth)

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Acesso restrito a administradores.',
    )
    expect(screen.queryByRole('table')).not.toBeInTheDocument()
  })

  it('shows other failures and empty results', async () => {
    let status = 503
    const { auth, paths } = signedIn(() => (status === 200 ? json(200, pagina([])) : json(status, {})))
    renderApp('/admin/auditoria', auth)
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Não foi possível carregar a auditoria.',
    )

    status = 400
    fireEvent.change(screen.getByLabelText('Tipo'), { target: { value: 'LOGIN' } })
    fireEvent.click(screen.getByRole('button', { name: 'Filtrar' }))
    expect(await screen.findByText('Filtros inválidos. Confira o tipo e as datas.')).toBeInTheDocument()

    status = 200
    fireEvent.click(screen.getByRole('button', { name: 'Limpar' }))
    expect(await screen.findByText('Nenhum registro encontrado.')).toBeInTheDocument()
    expect(query(paths[paths.length - 1]).has('tipo')).toBe(false)
  })

  it('does not search with a period that ends before it starts', async () => {
    const { auth, paths } = signedIn(() => json(200, pagina([registro(1)])))
    renderApp('/admin/auditoria', auth)
    await screen.findByRole('table')

    fireEvent.change(screen.getByLabelText('De'), { target: { value: '2026-12-02' } })
    fireEvent.change(screen.getByLabelText('Até'), { target: { value: '2026-12-01' } })

    expect(screen.getByRole('alert')).toHaveTextContent(
      'A data final deve ser igual ou posterior à inicial.',
    )
    expect(screen.getByRole('button', { name: 'Filtrar' })).toBeDisabled()
    expect(paths).toHaveLength(1)
  })
})

describe('Audit details', () => {
  it('summarizes each kind of record', () => {
    const base = registro(1)
    expect(resumoDetalhes(base)).toBe('Cliente eventflow-spa')
    expect(resumoDetalhes({ ...base, tipo: 'LOGOUT', detalhes: {} })).toBe('')
    expect(
      resumoDetalhes({
        ...base,
        tipo: 'FALHA_LOGIN',
        detalhes: { erro: 'invalid_user_credentials' },
      }),
    ).toBe('Senha incorreta')
    expect(resumoDetalhes({ ...base, tipo: 'FALHA_LOGIN', detalhes: { erro: 'outro' } })).toBe(
      'outro',
    )
    expect(resumoDetalhes({ ...base, tipo: 'TROCA_SENHA', detalhes: { origem: 'USUARIO' } })).toBe(
      'Pelo próprio usuário',
    )
    expect(resumoDetalhes({ ...base, tipo: 'TROCA_SENHA', detalhes: { origem: 'ADMIN' } })).toBe(
      'Redefinida por um administrador',
    )
    expect(
      resumoDetalhes({
        ...base,
        tipo: 'ALTERACAO_PAPEL',
        detalhes: { operacao: 'REMOCAO', papeis: ['OPERADOR', 'ADMIN'] },
      }),
    ).toBe('Removido: OPERADOR, ADMIN')
    expect(resumoDetalhes({ ...base, tipo: 'BLOQUEIO', detalhes: { motivo: 'ADMIN' } })).toBe(
      'Desabilitada por um administrador',
    )
    expect(
      resumoDetalhes({
        ...base,
        tipo: 'BLOQUEIO',
        detalhes: { motivo: 'FORCA_BRUTA', falhas: 30 },
      }),
    ).toBe('Proteção contra força bruta após 30 falhas')
  })

  it('builds the path with only the criteria given', () => {
    expect(auditoriaPath({ usuario: '', tipo: '', de: '', ate: '' }, 2, 50)).toBe(
      `${PATH}?page=2&size=50`,
    )
  })
})
