import { fireEvent, render, screen } from '@testing-library/react'
import { RouterProvider, createMemoryRouter } from 'react-router'
import { describe, expect, it } from 'vitest'
import { routes } from './routes'

function open(path: string) {
  const router = createMemoryRouter(routes, { initialEntries: [path] })
  render(<RouterProvider router={router} />)
  return router
}

const PAGES: [string, string][] = [
  ['/', 'Catálogo de eventos'],
  ['/eventos/42', 'Evento'],
  ['/login', 'Entrar'],
  ['/meus-ingressos', 'Meus ingressos'],
  ['/organizador', 'Painel do organizador'],
  ['/operador', 'Painel do operador'],
  ['/admin', 'Administração'],
  ['/caminho-que-nao-existe', 'Página não encontrada'],
]

describe('SPA routes', () => {
  it.each(PAGES)('%s shows "%s" inside the shared layout', (path, title) => {
    open(path)

    expect(screen.getByRole('heading', { level: 1, name: title })).toBeInTheDocument()
    expect(screen.getByRole('banner')).toHaveTextContent('EventFlow')
    expect(screen.getByRole('navigation', { name: 'Navegação principal' })).toBeInTheDocument()
  })

  it('the evento page receives the route id', () => {
    open('/eventos/42')

    expect(screen.getByText('Evento 42')).toBeInTheDocument()
  })

  it('the not-found page links to the catalogo', () => {
    open('/caminho-que-nao-existe')

    expect(screen.getByRole('link', { name: 'Voltar ao catálogo' })).toHaveAttribute('href', '/')
  })

  it('the header links to the initial routes', () => {
    open('/')

    const nav = screen.getByRole('navigation', { name: 'Navegação principal' })
    const targets = Array.from(nav.querySelectorAll('a')).map((a) => a.getAttribute('href'))
    expect(targets).toEqual(['/', '/meus-ingressos', '/organizador', '/operador', '/admin', '/login'])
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
})
