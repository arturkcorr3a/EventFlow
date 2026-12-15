import { fireEvent, screen, waitFor } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { renderApp } from '../test/render'

/** Query parameters of the only redirect the SPA made. */
async function redirectParams(redirects: string[]): Promise<URLSearchParams> {
  await waitFor(() => expect(redirects).toHaveLength(1))
  return new URL(redirects[0]).searchParams
}

describe('Login page', () => {
  it('"Entrar" starts the authorization code flow with PKCE S256', async () => {
    const { redirects } = renderApp('/login')

    fireEvent.click(screen.getByRole('button', { name: 'Entrar' }))

    const params = await redirectParams(redirects)
    expect(redirects[0]).toMatch(
      /^http:\/\/localhost:8180\/realms\/eventflow\/protocol\/openid-connect\/auth\?/,
    )
    expect(params.get('response_type')).toBe('code')
    expect(params.get('client_id')).toBe('eventflow-spa')
    expect(params.get('redirect_uri')).toBe('http://localhost:5173/auth/callback')
    expect(params.get('scope')).toBe('openid profile email')
    expect(params.get('code_challenge')).toMatch(/^[A-Za-z0-9_-]{43}$/)
    expect(params.get('code_challenge_method')).toBe('S256')
    expect(params.get('state')).toBeTruthy()
    expect(params.has('prompt')).toBe(false)
  })

  it('"Criar conta" opens the registration form of the provider', async () => {
    const { redirects } = renderApp('/login')

    fireEvent.click(screen.getByRole('button', { name: 'Criar conta' }))

    const params = await redirectParams(redirects)
    expect(params.get('prompt')).toBe('create')
    expect(params.get('code_challenge_method')).toBe('S256')
  })

  it('never asks for a password itself', () => {
    renderApp('/login')

    expect(document.querySelector('input[type="password"]')).toBeNull()
  })

  it('shows the failure message when the callback sends it back', () => {
    const { router } = renderApp('/')

    void router.navigate('/login', { state: { loginFailed: true } })

    return waitFor(() =>
      expect(screen.getByRole('alert')).toHaveTextContent(
        'Não foi possível entrar. Tente novamente.',
      ),
    )
  })

  it('has no failure message on a normal visit', () => {
    renderApp('/login')

    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })
})
