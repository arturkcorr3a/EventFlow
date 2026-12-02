import { describe, expect, it, vi } from 'vitest'
import { obterPainelOperacional } from './painelOperacional'

describe('painelOperacional API', () => {
  it('calls the operador endpoint with the selected window', async () => {
    const authRequest = vi.fn().mockResolvedValue({ fonteDisponivel: true })

    await obterPainelOperacional(authRequest, 'operador', 30)

    expect(authRequest).toHaveBeenCalledWith('/api/telemetria/operador/painel?janelaMinutos=30')
  })

  it('calls the admin endpoint with the default 15-minute window', async () => {
    const authRequest = vi.fn().mockResolvedValue({ fonteDisponivel: true })

    await obterPainelOperacional(authRequest, 'admin')

    expect(authRequest).toHaveBeenCalledWith('/api/telemetria/admin/painel?janelaMinutos=15')
  })
})
