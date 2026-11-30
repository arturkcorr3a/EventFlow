import { fireEvent, screen, waitFor } from '@testing-library/react'
import { User } from 'oidc-client-ts'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { createTestAuth } from '../test/auth'
import { renderApp } from '../test/render'

/** The browser arrives at the callback with these query parameters. */
function arriveAtCallback(query: string) {
  window.history.replaceState({}, '', `/auth/callback?${query}`)
}

/** What the token exchange would return for a login started at returnTo. */
function userFromCallback(returnTo: unknown): User {
  return new User({
    access_token: 'access-token-of-ana',
    token_type: 'Bearer',
    profile: { sub: 'ana', iss: 'issuer', aud: 'eventflow-spa', exp: 0, iat: 0, name: 'Ana Souza' },
    expires_at: Math.floor(Date.now() / 1000) + 300,
    userState: { returnTo },
  })
}

afterEach(() => {
  window.history.replaceState({}, '', '/')
  vi.unstubAllGlobals()
})

describe('Login callback', () => {
  it('after a successful login, goes back to the page where it started', async () => {
    const auth = createTestAuth()
    vi.spyOn(auth.userManager, 'signinRedirectCallback').mockResolvedValue(
      userFromCallback('/perfil'),
    )

    const { router } = renderApp('/auth/callback', auth)

    await waitFor(() => expect(router.state.location.pathname).toBe('/perfil'))
    expect(await screen.findByRole('link', { name: 'Ana Souza' })).toHaveAttribute(
      'href',
      '/perfil',
    )
  })

  it('a login started on the login page itself ends at the catalog', async () => {
    const auth = createTestAuth()
    vi.spyOn(auth.userManager, 'signinRedirectCallback').mockResolvedValue(
      userFromCallback('/login'),
    )

    const { router } = renderApp('/auth/callback', auth)

    await waitFor(() => expect(router.state.location.pathname).toBe('/'))
  })

  it('an error from the provider shows the failure message and keeps the user out', async () => {
    // Start a real login, so that the state of the callback is known to the SPA.
    const auth = createTestAuth()
    renderApp('/login', auth)
    fireEvent.click(screen.getByRole('button', { name: 'Entrar' }))
    await waitFor(() => expect(auth.redirects).toHaveLength(1))
    const state = new URL(auth.redirects[0]).searchParams.get('state')
    arriveAtCallback(`error=access_denied&state=${state}`)

    const { router } = renderApp('/auth/callback', auth)

    await waitFor(() => expect(router.state.location.pathname).toBe('/login'))
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Não foi possível entrar. Tente novamente.',
    )
    expect(await auth.userManager.getUser()).toBeNull()
  })

  it('an unknown state is not exchanged for tokens', async () => {
    const fetchSpy = vi.fn()
    vi.stubGlobal('fetch', fetchSpy)
    arriveAtCallback('code=abc&state=not-started-in-this-tab')

    const { router, userManager } = renderApp('/auth/callback')

    await waitFor(() => expect(router.state.location.pathname).toBe('/login'))
    expect(await screen.findByRole('alert')).toHaveTextContent('Não foi possível entrar.')
    expect(fetchSpy).not.toHaveBeenCalled()
    expect(await userManager.getUser()).toBeNull()
  })
})
