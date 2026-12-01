import { fireEvent, screen, waitFor } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { authorizationOf, callsTo, createTestAuth } from '../test/auth'
import { renderApp } from '../test/render'
import type { Perfil } from './PerfilPage'

const PERFIL: Perfil = {
  id: '7d5c0f3e-1111-4000-8000-000000000001',
  nome: 'Ana Souza',
  email: 'ana@example.com',
  estado: 'ATIVO',
  papeis: ['CLIENTE'],
  criadoEm: '2026-11-30T12:00:00Z',
}

function json(status: number, body: unknown) {
  return new Response(JSON.stringify(body), { status })
}

describe('Perfil page', () => {
  it('fetches the profile with the access token and shows it', async () => {
    const auth = createTestAuth({ session: true })
    auth.iam.routes['GET /api/iam/me'] = () => json(200, PERFIL)

    renderApp('/perfil', auth)

    expect(await screen.findByText('ana@example.com')).toBeInTheDocument()
    expect(screen.getByText('Cliente')).toBeInTheDocument()
    expect(screen.getByText('30/11/2026')).toBeInTheDocument()
    const [call] = callsTo(auth.iam, 'GET', '/api/iam/me')
    expect(authorizationOf(call)).toBe(`Bearer ${auth.iam.issued[0]}`)
  })

  it('without a session, offers login and does not call the API', async () => {
    const { redirects, iam } = renderApp('/perfil')

    fireEvent.click(await screen.findByRole('button', { name: 'Entrar' }))

    await waitFor(() => expect(redirects).toHaveLength(1))
    expect(callsTo(iam, 'GET', '/api/iam/me')).toHaveLength(0)
  })

  it('with an access token refused by the API, renews the session and loads the profile', async () => {
    const auth = createTestAuth({ session: true })
    auth.iam.routes['GET /api/iam/me'] = (call) =>
      authorizationOf(call) === `Bearer ${auth.iam.issued[0]}` ? json(401, {}) : json(200, PERFIL)

    renderApp('/perfil', auth)

    expect(await screen.findByText('ana@example.com')).toBeInTheDocument()
    expect(callsTo(auth.iam, 'GET', '/api/iam/me').map(authorizationOf)).toContain(
      `Bearer ${auth.iam.issued[1]}`,
    )
  })

  it('shows an error when the profile cannot be loaded', async () => {
    const auth = createTestAuth({ session: true })
    auth.iam.routes['GET /api/iam/me'] = () => json(503, {})

    renderApp('/perfil', auth)

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Não foi possível carregar o perfil.',
    )
  })
})
