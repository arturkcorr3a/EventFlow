import { fireEvent, screen, within } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { api } from '../api/client'
import { createTestAuth } from '../test/auth'
import { renderApp } from '../test/render'

function open(path: string) {
  return renderApp(path).router
}

const PAGES: [string, string][] = [
  ['/', 'Catálogo de eventos'],
  ['/eventos/42', 'Evento'],
  ['/login', 'Entrar'],
  ['/perfil', 'Meu perfil'],
  ['/reservas/abc', 'Sua reserva'],
  ['/meus-ingressos', 'Meus ingressos'],
  ['/caminho-que-nao-existe', 'Página não encontrada'],
]

/** Pages under a role prefix (US-14): opened by the default test user, who has every role. */
const ROLE_PAGES: [string, string][] = [
  ['/organizador', 'Painel do organizador'],
  ['/organizador/eventos', 'Meus eventos'],
  ['/organizador/eventos/novo', 'Novo evento'],
  ['/organizador/eventos/ev-1/mapa', 'Mapa de assentos'],
  ['/organizador/eventos/ev-1/lotes', 'Lotes de venda'],
  ['/operador', 'Painel do operador'],
  ['/admin', 'Administração'],
]

describe('SPA routes', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    // Pages that read the API show their error state; these tests are about routing.
    vi.spyOn(api, 'request').mockRejectedValue(new Error('no api in routing tests'))
  })

  it.each(PAGES)('%s shows "%s" inside the shared layout', (path, title) => {
    open(path)

    expect(screen.getByRole('heading', { level: 1, name: title })).toBeInTheDocument()
    expect(screen.getByRole('banner')).toHaveTextContent('EventFlow')
    expect(screen.getByRole('navigation', { name: 'Navegação principal' })).toBeInTheDocument()
  })

  it.each(ROLE_PAGES)('%s shows "%s" to whom has the role', async (path, title) => {
    renderApp(path, createTestAuth({ session: true }))

    expect(await screen.findByRole('heading', { level: 1, name: title })).toBeInTheDocument()
    expect(screen.getByRole('banner')).toHaveTextContent('EventFlow')
  })

  it('the evento page asks the catalog for the route id', () => {
    open('/eventos/42')

    expect(api.request).toHaveBeenCalledWith('/api/inventario/catalogo/eventos/42')
  })

  it('the not-found page links to the catalogo', () => {
    open('/caminho-que-nao-existe')

    expect(screen.getByRole('link', { name: 'Voltar ao catálogo' })).toHaveAttribute('href', '/')
  })

  it('without a session, the header links only to the pages anyone may open', () => {
    open('/')

    const nav = screen.getByRole('navigation', { name: 'Navegação principal' })
    const targets = Array.from(nav.querySelectorAll('a')).map((a) => a.getAttribute('href'))
    expect(targets).toEqual(['/', '/meus-ingressos', '/login'])
  })

  it('navigates through the header without reloading the document', async () => {
    const router = open('/')
    const header = screen.getByRole('banner')

    // fireEvent returns false when the click's default action (a full reload) was prevented.
    const wouldReload = fireEvent.click(screen.getByRole('link', { name: 'Meus ingressos' }))

    expect(wouldReload).toBe(false)
    expect(
      await screen.findByRole('heading', { level: 1, name: 'Meus ingressos' }),
    ).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/meus-ingressos')
    expect(screen.getByRole('banner')).toBe(header)
  })

  it('without a session, the header offers "Entrar"', async () => {
    open('/')

    const nav = screen.getByRole('navigation', { name: 'Navegação principal' })
    expect(await within(nav).findByRole('link', { name: 'Entrar' })).toHaveAttribute(
      'href',
      '/login',
    )
    expect(within(nav).queryByRole('button', { name: 'Sair' })).not.toBeInTheDocument()
  })

  it('with a session, the header shows the user name linking to the profile and "Sair"', async () => {
    renderApp('/', createTestAuth({ session: true, name: 'Ana Souza' }))

    const nav = screen.getByRole('navigation', { name: 'Navegação principal' })
    expect(await within(nav).findByRole('link', { name: 'Ana Souza' })).toHaveAttribute(
      'href',
      '/perfil',
    )
    expect(within(nav).queryByRole('link', { name: 'Entrar' })).not.toBeInTheDocument()
    expect(within(nav).getByRole('button', { name: 'Sair' })).toBeInTheDocument()
  })
})
