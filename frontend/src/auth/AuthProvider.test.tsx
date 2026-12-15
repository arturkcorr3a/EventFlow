import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { ApiError } from '../api/client'
import { authorizationOf, callsTo, createTestAuth } from '../test/auth'
import type { Call, TestAuth } from '../test/auth'
import { renderApp } from '../test/render'
import { AuthProvider } from './AuthProvider'
import { useAuth } from './context'
import type { AuthContextValue } from './context'
import { safeReturnPath } from './returnPath'

function header() {
  return within(screen.getByRole('navigation', { name: 'Navegação principal' }))
}

/** Renders only the provider and hands back its context, for calls made outside any page. */
async function renderProvider(auth: TestAuth): Promise<{ current: AuthContextValue }> {
  const context = {} as { current: AuthContextValue }
  function Probe() {
    context.current = useAuth()
    return null
  }
  render(
    <AuthProvider oidcClient={auth.oidcClient} http={auth.http} navigate={auth.navigate}>
      <Probe />
    </AuthProvider>,
  )
  await waitFor(() => expect(context.current.user).not.toBeUndefined())
  return context
}

/** GET /api/data answers 200 with the token it received, unless the token is rejected. */
function serveData(auth: TestAuth) {
  auth.iam.routes['GET /api/data'] = (call: Call) =>
    auth.iam.rejected.has(authorizationOf(call)?.replace('Bearer ', '') ?? '')
      ? new Response('{}', { status: 401 })
      : new Response(JSON.stringify({ token: authorizationOf(call) }), { status: 200 })
}

describe('Session', () => {
  it('survives a reload: the session cookie gives a new access token', async () => {
    const auth = createTestAuth({ session: true })

    renderApp('/', auth)

    expect(await header().findByRole('link', { name: 'Ana Souza' })).toBeInTheDocument()
    expect(callsTo(auth.iam, 'POST', '/api/iam/sessao/renovacao')).toHaveLength(1)
  })

  it('without a session cookie, the user is not authenticated and nothing is authorized', async () => {
    const auth = createTestAuth()

    const context = await renderProvider(auth)

    expect(context.current.user).toBeNull()
    await expect(context.current.authRequest('/api/data')).rejects.toBeInstanceOf(ApiError)
    expect(callsTo(auth.iam, 'GET', '/api/data')).toHaveLength(0)
  })

  it('keeps tokens out of the browser storage', async () => {
    localStorage.clear()
    sessionStorage.clear()
    const auth = createTestAuth({ session: true, storage: sessionStorage })

    renderApp('/', auth)
    await header().findByRole('link', { name: 'Ana Souza' })

    const stored = JSON.stringify({ ...localStorage }) + JSON.stringify({ ...sessionStorage })
    expect(auth.iam.issued).not.toHaveLength(0)
    auth.iam.issued.forEach((token) => expect(stored).not.toContain(token))
  })

  it('renews the access token shortly before it expires, without any action', async () => {
    const auth = createTestAuth({ session: true })
    // 31 s of validity: the renewal is due 30 s before the end, so after about one second.
    auth.iam.nextExpiresIn = [31]
    serveData(auth)
    const context = await renderProvider(auth)

    await waitFor(() => expect(auth.iam.issued).toHaveLength(2), { timeout: 3000 })

    await waitFor(() => expect(context.current.user?.accessToken).toBe(auth.iam.issued[1]))
    expect(context.current.user?.name).toBe('Ana Souza')
  })

  it('renews an expired access token before sending it', async () => {
    const auth = createTestAuth({ session: true })
    // Already expired when received.
    auth.iam.nextExpiresIn = [-1]
    serveData(auth)
    const context = await renderProvider(auth)

    await act(() => context.current.authRequest('/api/data'))

    const sent = callsTo(auth.iam, 'GET', '/api/data').map(authorizationOf)
    expect(sent).not.toContain(`Bearer ${auth.iam.issued[0]}`)
    expect(sent).toHaveLength(1)
  })
})

describe('Authenticated calls', () => {
  it('on 401, renews once and repeats the call with the new token', async () => {
    const auth = createTestAuth({ session: true })
    serveData(auth)
    const context = await renderProvider(auth)
    auth.iam.rejected.add(auth.iam.issued[0])

    const result = await act(() => context.current.authRequest<{ token: string }>('/api/data'))

    expect(result.token).toBe(`Bearer ${auth.iam.issued[1]}`)
    expect(callsTo(auth.iam, 'GET', '/api/data')).toHaveLength(2)
  })

  it('when the renewal also fails, does not repeat the call and ends the session', async () => {
    const auth = createTestAuth({ session: true })
    serveData(auth)
    const context = await renderProvider(auth)
    auth.iam.rejected.add(auth.iam.issued[0])
    auth.iam.sessionActive = false

    const error = await act(() => context.current.authRequest('/api/data').catch((e) => e))

    expect(error).toBeInstanceOf(ApiError)
    expect(error).toMatchObject({ status: 401 })
    expect(callsTo(auth.iam, 'GET', '/api/data')).toHaveLength(1)
    await waitFor(() => expect(context.current.user).toBeNull())
  })

  it('two calls rejected at the same time share a single renewal', async () => {
    const auth = createTestAuth({ session: true })
    serveData(auth)
    const context = await renderProvider(auth)
    auth.iam.rejected.add(auth.iam.issued[0])

    const results = await act(() =>
      Promise.all([
        context.current.authRequest<{ token: string }>('/api/data'),
        context.current.authRequest<{ token: string }>('/api/data'),
      ]),
    )

    // One renewal on load, one for both calls.
    expect(callsTo(auth.iam, 'POST', '/api/iam/sessao/renovacao')).toHaveLength(2)
    expect(results.map((result) => result.token)).toEqual([
      `Bearer ${auth.iam.issued[1]}`,
      `Bearer ${auth.iam.issued[1]}`,
    ])
  })
})

describe('Logout', () => {
  it('"Sair" ends the session in the IAM and shows "Entrar"', async () => {
    const auth = createTestAuth({ session: true })
    renderApp('/', auth)

    fireEvent.click(await header().findByRole('button', { name: 'Sair' }))

    expect(await header().findByRole('link', { name: 'Entrar' })).toBeInTheDocument()
    expect(callsTo(auth.iam, 'DELETE', '/api/iam/sessao')).toHaveLength(1)
    expect(callsTo(auth.iam, 'DELETE', '/api/iam/sessao')[0].init.credentials).toBe('include')
    expect(auth.iam.sessionActive).toBe(false)
  })

  it('ends the session in the SPA even when the IAM cannot be reached', async () => {
    const auth = createTestAuth({ session: true })
    auth.iam.logoutUnreachable = true
    renderApp('/', auth)

    fireEvent.click(await header().findByRole('button', { name: 'Sair' }))

    expect(await header().findByRole('link', { name: 'Entrar' })).toBeInTheDocument()
    expect(header().queryByRole('button', { name: 'Sair' })).not.toBeInTheDocument()
  })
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
