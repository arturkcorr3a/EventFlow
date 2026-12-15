import { cleanup, fireEvent, screen, waitFor } from '@testing-library/react'
import { afterEach, describe, expect, it } from 'vitest'
import { VALID_CODE, callsTo, createTestAuth } from '../test/auth'
import type { TestAuth } from '../test/auth'
import { renderApp } from '../test/render'

/** Starts a real login from the given page and returns the state the provider will send back. */
async function startLogin(auth: TestAuth, page: string): Promise<string> {
  renderApp(page, auth)
  fireEvent.click(await screen.findByRole('button', { name: 'Entrar' }))
  await waitFor(() => expect(auth.redirects).toHaveLength(1))
  cleanup()
  return new URL(auth.redirects[0]).searchParams.get('state')!
}

/** The browser arrives at the callback with these query parameters. */
function arriveAtCallback(query: string) {
  window.history.replaceState({}, '', `/auth/callback?${query}`)
}

afterEach(() => {
  window.history.replaceState({}, '', '/')
})

describe('Login callback', () => {
  it('hands the code and verifier to the IAM, never to the token endpoint', async () => {
    const auth = createTestAuth()
    const state = await startLogin(auth, '/login')
    arriveAtCallback(`code=${VALID_CODE}&state=${state}`)

    renderApp('/auth/callback', auth)

    await waitFor(() => expect(callsTo(auth.iam, 'POST', '/api/iam/sessao')).toHaveLength(1))
    const call = callsTo(auth.iam, 'POST', '/api/iam/sessao')[0]
    const body = JSON.parse(String(call.init.body))
    expect(body.code).toBe(VALID_CODE)
    expect(body.codeVerifier).toMatch(/^[A-Za-z0-9_-]{43,128}$/)
    expect(body.redirectUri).toBe('http://localhost:5173/auth/callback')
    expect(call.init.credentials).toBe('include')
    expect(auth.iam.calls.every((c) => c.path.startsWith('/api/iam/sessao'))).toBe(true)
  })

  it('after a successful login, goes back to the page where it started', async () => {
    const auth = createTestAuth()
    const state = await startLogin(auth, '/perfil')
    arriveAtCallback(`code=${VALID_CODE}&state=${state}`)

    const { router } = renderApp('/auth/callback', auth)

    await waitFor(() => expect(router.state.location.pathname).toBe('/perfil'))
    expect(await screen.findByRole('link', { name: 'Ana Souza' })).toHaveAttribute(
      'href',
      '/perfil',
    )
  })

  it('a login started on the login page itself ends at the catalog', async () => {
    const auth = createTestAuth()
    const state = await startLogin(auth, '/login')
    arriveAtCallback(`code=${VALID_CODE}&state=${state}`)

    const { router } = renderApp('/auth/callback', auth)

    await waitFor(() => expect(router.state.location.pathname).toBe('/'))
    expect(await screen.findByRole('link', { name: 'Ana Souza' })).toBeInTheDocument()
  })

  it('an error from the provider shows the failure message and keeps the user out', async () => {
    const auth = createTestAuth()
    const state = await startLogin(auth, '/login')
    arriveAtCallback(`error=access_denied&state=${state}`)

    const { router } = renderApp('/auth/callback', auth)

    await waitFor(() => expect(router.state.location.pathname).toBe('/login'))
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Não foi possível entrar. Tente novamente.',
    )
    expect(callsTo(auth.iam, 'POST', '/api/iam/sessao')).toHaveLength(0)
    expect(auth.iam.sessionActive).toBe(false)
  })

  it('an unknown state is not handed to the IAM', async () => {
    arriveAtCallback(`code=${VALID_CODE}&state=not-started-in-this-tab`)

    const { router, iam } = renderApp('/auth/callback')

    await waitFor(() => expect(router.state.location.pathname).toBe('/login'))
    expect(await screen.findByRole('alert')).toHaveTextContent('Não foi possível entrar.')
    expect(callsTo(iam, 'POST', '/api/iam/sessao')).toHaveLength(0)
  })

  it('a code refused by the IAM shows the failure message', async () => {
    const auth = createTestAuth()
    const state = await startLogin(auth, '/login')
    arriveAtCallback(`code=used-code&state=${state}`)

    const { router } = renderApp('/auth/callback', auth)

    await waitFor(() => expect(router.state.location.pathname).toBe('/login'))
    expect(await screen.findByRole('alert')).toHaveTextContent('Não foi possível entrar.')
  })
})
