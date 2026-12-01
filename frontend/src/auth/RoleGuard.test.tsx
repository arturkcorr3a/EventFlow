import { act, fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { api } from '../api/client'
import { createTestAuth } from '../test/auth'
import { renderApp } from '../test/render'

function nav() {
  return within(screen.getByRole('navigation', { name: 'Navegação principal' }))
}

/** Labels of the header links, without the user name. */
async function menu(name = 'Ana Souza') {
  await nav().findByRole('link', { name })
  return nav()
    .getAllByRole('link')
    .map((link) => link.textContent)
    .filter((label) => label !== name)
}

afterEach(() => {
  vi.restoreAllMocks()
})

describe('Role guard (US-14)', () => {
  it('without a session, a role page offers login back to it and does not call the API', async () => {
    const request = vi.spyOn(api, 'request')
    const { redirects } = renderApp('/organizador/eventos')

    fireEvent.click(await screen.findByRole('button', { name: 'Entrar' }))

    await waitFor(() => expect(redirects).toHaveLength(1))
    expect(screen.getByRole('heading', { level: 1, name: 'Acesso restrito' })).toBeInTheDocument()
    expect(request).not.toHaveBeenCalled()
  })

  it('a Cliente on an Organizador page sees "Acesso negado" and the page is not rendered', async () => {
    const request = vi.spyOn(api, 'request')

    renderApp('/organizador/eventos', createTestAuth({ session: true, roles: ['CLIENTE'] }))

    expect(
      await screen.findByRole('heading', { level: 1, name: 'Acesso negado' }),
    ).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Voltar ao catálogo' })).toHaveAttribute('href', '/')
    expect(screen.queryByRole('heading', { name: 'Meus eventos' })).not.toBeInTheDocument()
    expect(request).not.toHaveBeenCalled()
  })

  it('a new route under a protected prefix is guarded too', async () => {
    renderApp(
      '/admin/organizadores',
      createTestAuth({ session: true, roles: ['CLIENTE', 'ORGANIZADOR', 'OPERADOR'] }),
    )

    expect(
      await screen.findByRole('heading', { level: 1, name: 'Acesso negado' }),
    ).toBeInTheDocument()
  })

  it('whom has the role sees the page', async () => {
    renderApp('/operador', createTestAuth({ session: true, roles: ['CLIENTE', 'OPERADOR'] }))

    expect(
      await screen.findByRole('heading', { level: 1, name: 'Painel do operador' }),
    ).toBeInTheDocument()
  })

  it('a path that only looks like a prefix is not guarded', () => {
    renderApp('/organizadores-parceiros')

    expect(
      screen.getByRole('heading', { level: 1, name: 'Página não encontrada' }),
    ).toBeInTheDocument()
  })
})

describe('Menu by role (US-14)', () => {
  it('without a session, no role link', async () => {
    renderApp('/')

    await nav().findByRole('link', { name: 'Entrar' })
    expect(nav().getAllByRole('link').map((link) => link.textContent)).toEqual([
      'Catálogo',
      'Meus ingressos',
      'Entrar',
    ])
  })

  it('a Cliente sees only the catalog and the tickets', async () => {
    renderApp('/', createTestAuth({ session: true, roles: ['CLIENTE'] }))

    expect(await menu()).toEqual(['Catálogo', 'Meus ingressos'])
  })

  it('a Cliente who is also Organizador sees the Organizador links', async () => {
    renderApp('/', createTestAuth({ session: true, roles: ['CLIENTE', 'ORGANIZADOR'] }))

    expect(await menu()).toEqual(['Catálogo', 'Meus ingressos', 'Organizador', 'Meus eventos'])
  })

  it('whom has every role sees every link, in order', async () => {
    renderApp('/', createTestAuth({ session: true }))

    expect(await menu()).toEqual([
      'Catálogo',
      'Meus ingressos',
      'Organizador',
      'Operador',
      'Administração',
      'Meus eventos',
    ])
  })

  it('a role given in the provider shows up after the session is renewed', async () => {
    const auth = createTestAuth({ session: true, roles: ['CLIENTE'] })
    // 31 s of validity: the renewal is due 30 s before the end, so after about one second.
    auth.iam.nextExpiresIn = [31]
    renderApp('/', auth)
    expect(await menu()).toEqual(['Catálogo', 'Meus ingressos'])

    act(() => {
      auth.iam.roles = ['CLIENTE', 'ORGANIZADOR']
    })

    expect(await nav().findByRole('link', { name: 'Organizador' }, { timeout: 3000 })).toHaveAttribute(
      'href',
      '/organizador',
    )
  })
})

describe('Administration hub (US-14)', () => {
  it('links to the administration areas', async () => {
    renderApp('/admin', createTestAuth({ session: true, roles: ['CLIENTE', 'ADMIN'] }))

    expect(await screen.findByRole('link', { name: 'Organizadores' })).toHaveAttribute(
      'href',
      '/admin/organizadores',
    )
    expect(screen.getByRole('link', { name: 'Usuários' })).toHaveAttribute('href', '/admin/usuarios')
    expect(screen.getByRole('link', { name: 'Auditoria de credenciais' })).toHaveAttribute(
      'href',
      '/admin/auditoria',
    )
  })
})
