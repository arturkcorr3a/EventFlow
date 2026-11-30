import { screen, waitFor, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { createTestAuth, signIn } from '../test/auth'
import { renderApp } from '../test/render'
import { safeReturnPath } from './returnPath'

function header() {
  return within(screen.getByRole('navigation', { name: 'Navegação principal' }))
}

describe('Session', () => {
  it('survives a reload of the page in the same tab', async () => {
    const auth = createTestAuth()
    await signIn(auth.userManager, 'Ana Souza')

    // A reload mounts the SPA again over the same storage.
    renderApp('/', auth)

    expect(await header().findByRole('link', { name: 'Ana Souza' })).toBeInTheDocument()
  })

  it('ends when the access token expires', async () => {
    const auth = createTestAuth()
    await signIn(auth.userManager, 'Ana Souza', -60)

    renderApp('/', auth)

    await waitFor(() => expect(header().getByRole('link', { name: 'Entrar' })).toBeInTheDocument())
    expect(header().queryByRole('link', { name: 'Ana Souza' })).not.toBeInTheDocument()
  })

  it('ends while the page is open, when the token expires', async () => {
    const auth = createTestAuth()
    // signIn rounds expires_at down to the second, so 1 s left anywhere between 0 and 1 s
    // and the token could expire before the first render on a slow CI runner.
    await signIn(auth.userManager, 'Ana Souza', 3)
    renderApp('/', auth)
    expect(await header().findByRole('link', { name: 'Ana Souza' })).toBeInTheDocument()

    await waitFor(
      () => expect(header().getByRole('link', { name: 'Entrar' })).toBeInTheDocument(),
      { timeout: 5000 },
    )
  }, 10_000)
})

describe('safeReturnPath', () => {
  it.each([
    ['/perfil', '/perfil'],
    ['/eventos/42?setor=pista', '/eventos/42?setor=pista'],
    ['/login', '/'],
    ['/auth/callback', '/'],
    ['//evil.example.com', '/'],
    ['https://evil.example.com', '/'],
    [undefined, '/'],
    [42, '/'],
  ])('%s → %s', (returnTo, expected) => {
    expect(safeReturnPath(returnTo)).toBe(expected)
  })
})
