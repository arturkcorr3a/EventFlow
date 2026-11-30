import { fireEvent, screen, waitFor } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { ApiError, api } from '../api/client'
import { createTestAuth, signIn } from '../test/auth'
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

afterEach(() => {
  vi.restoreAllMocks()
})

describe('Perfil page', () => {
  it('fetches the profile with the access token and shows it', async () => {
    const request = vi.spyOn(api, 'request').mockResolvedValue(PERFIL)
    const auth = createTestAuth()
    await signIn(auth.userManager)

    renderApp('/perfil', auth)

    expect(await screen.findByText('ana@example.com')).toBeInTheDocument()
    expect(screen.getByText('Cliente')).toBeInTheDocument()
    expect(screen.getByText('30/11/2026')).toBeInTheDocument()
    expect(request).toHaveBeenCalledWith('/api/iam/me', {
      headers: { Authorization: 'Bearer access-token-of-ana' },
    })
  })

  it('without a session, offers login and does not call the API', async () => {
    const request = vi.spyOn(api, 'request')
    const { redirects } = renderApp('/perfil')

    fireEvent.click(await screen.findByRole('button', { name: 'Entrar' }))

    await waitFor(() => expect(redirects).toHaveLength(1))
    expect(request).not.toHaveBeenCalled()
  })

  it('with an expired access token, behaves as without a session', async () => {
    const request = vi.spyOn(api, 'request')
    const auth = createTestAuth()
    await signIn(auth.userManager, 'Ana Souza', -60)

    renderApp('/perfil', auth)

    expect(await screen.findByRole('button', { name: 'Entrar' })).toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'Ana Souza' })).not.toBeInTheDocument()
    expect(request).not.toHaveBeenCalled()
  })

  it('shows an error when the profile cannot be loaded', async () => {
    vi.spyOn(api, 'request').mockRejectedValue(new ApiError(503, undefined))
    const auth = createTestAuth()
    await signIn(auth.userManager)

    renderApp('/perfil', auth)

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Não foi possível carregar o perfil.',
    )
  })
})
