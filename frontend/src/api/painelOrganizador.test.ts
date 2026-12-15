import { describe, expect, it, vi } from 'vitest'
import {
  conectarMetricasWebSocket,
  mesclarAtualizacao,
  type AtualizacaoMetrica,
  type PainelOrganizadorDados,
} from './painelOrganizador'

const EVENTO_ID = 'a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d'

function basePainel(): PainelOrganizadorDados {
  return {
    eventoId: EVENTO_ID,
    eventoNome: 'Festival',
    acumulado: {
      visitas: 10,
      ingressosVendidos: 2,
      receita: 200,
      reservasCriadas: 3,
      reservasExpiradas: 1,
      reservasCanceladas: 0,
      pedidosPagos: 1,
      taxaConversao: 0.1,
      ocupacaoSetores: [
        { setorId: 's1', nome: 'Pista', capacidade: 100, lugaresVendidos: 2, taxaOcupacao: 0.02 },
      ],
    },
    janelas: [
      {
        janelaInicio: '2026-12-01T15:00:00Z',
        visitas: 10,
        ingressosVendidos: 2,
        receita: 200,
        reservasCriadas: 3,
        reservasExpiradas: 1,
        reservasCanceladas: 0,
        pedidosPagos: 1,
        taxaConversao: 0.1,
      },
    ],
  }
}

describe('painelOrganizador API helpers', () => {
  it('merges updates for existing and new 1-minute windows in chronological order', () => {
    const inicial = basePainel()
    const novaJanela: AtualizacaoMetrica = {
      eventoId: EVENTO_ID,
      janelaInicio: '2026-12-01T15:01:00Z',
      janela: {
        janelaInicio: '2026-12-01T15:01:00Z',
        visitas: 5,
        ingressosVendidos: 3,
        receita: 300,
        reservasCriadas: 2,
        reservasExpiradas: 0,
        reservasCanceladas: 0,
        pedidosPagos: 2,
        taxaConversao: 0.4,
      },
      acumulado: {
        ...inicial.acumulado,
        visitas: 15,
        ingressosVendidos: 5,
        receita: 500,
        pedidosPagos: 3,
        taxaConversao: 0.2,
      },
    }

    const afterInsert = mesclarAtualizacao(inicial, novaJanela)
    expect(afterInsert.janelas).toHaveLength(2)
    expect(afterInsert.janelas[1].janelaInicio).toBe('2026-12-01T15:01:00Z')
    expect(afterInsert.acumulado.receita).toBe(500)

    const replaceSame: AtualizacaoMetrica = {
      ...novaJanela,
      janela: { ...novaJanela.janela, ingressosVendidos: 4, receita: 400 },
      acumulado: { ...novaJanela.acumulado, ingressosVendidos: 6, receita: 600 },
    }
    const afterReplace = mesclarAtualizacao(afterInsert, replaceSame)
    expect(afterReplace.janelas).toHaveLength(2)
    expect(afterReplace.janelas[1].ingressosVendidos).toBe(4)
    expect(afterReplace.acumulado.receita).toBe(600)
  })

  it('connects WebSocket with access_token query param, delivers updates and closes cleanly', () => {
    const close = vi.fn()
    const fakeSocket = {
      readyState: 1,
      onopen: null as (() => void) | null,
      onmessage: null as ((e: MessageEvent) => void) | null,
      onerror: null as (() => void) | null,
      onclose: null as (() => void) | null,
      close,
    }
    const createSocket = vi.fn().mockReturnValue(fakeSocket)
    const onUpdate = vi.fn()
    const onStatus = vi.fn()

    const unsubscribe = conectarMetricasWebSocket(
      EVENTO_ID,
      'tok-123',
      { onUpdate, onStatus },
      { baseUrl: 'http://localhost:8080', createSocket },
    )

    expect(createSocket).toHaveBeenCalledWith(
      `ws://localhost:8080/api/telemetria/organizador/eventos/${EVENTO_ID}/ws?access_token=tok-123`,
    )
    expect(onStatus).toHaveBeenCalledWith('conectando')

    fakeSocket.onopen?.()
    expect(onStatus).toHaveBeenCalledWith('conectado')

    const sample: AtualizacaoMetrica = {
      eventoId: EVENTO_ID,
      janelaInicio: '2026-12-01T15:02:00Z',
      janela: basePainel().janelas[0],
      acumulado: basePainel().acumulado,
    }
    fakeSocket.onmessage?.({ data: JSON.stringify(sample) } as MessageEvent)
    expect(onUpdate).toHaveBeenCalledWith(sample)

    unsubscribe()
    expect(close).toHaveBeenCalledTimes(1)
  })
})
