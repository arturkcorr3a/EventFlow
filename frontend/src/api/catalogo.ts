import { api } from './client'
import type { Pagina } from './eventos'

/** A published event in the public list. */
export interface EventoPublico {
  id: string
  nome: string
  descricao: string
  categoria: string
  dataHora: string
  local: string
  cidade: string
  imagemUrl: string | null
  aberturaVendasEm: string
}

/** The lot on sale in a sector. */
export interface LoteVigente {
  id: string
  nome: string
  preco: number
  quantidadeDisponivel: number
  inicioVenda: string
  fimVenda: string
}

/** A sector on the event page. */
export interface SetorPublico {
  id: string
  nome: string
  tipo: 'PISTA' | 'NUMERADO'
  capacidade: number
  assentosLivres: number | null
  loteVigente: LoteVigente | null
  disponivel: boolean
}

export interface DetalheEvento {
  evento: EventoPublico
  setores: SetorPublico[]
}

export interface FiltrosCatalogo {
  q: string
  cidade: string
  categoria: string
  de: string
  ate: string
}

export const FILTROS_VAZIOS: FiltrosCatalogo = { q: '', cidade: '', categoria: '', de: '', ate: '' }

/** Public reads of the catalog; no token is sent. */
export const catalogoApi = {
  listar: (filtros: FiltrosCatalogo, page: number, size = 12) => {
    const params = new URLSearchParams()
    for (const [chave, valor] of Object.entries(filtros)) {
      if (valor.trim() !== '') {
        // Date inputs give yyyy-mm-dd; the API wants instants.
        params.set(
          chave,
          chave === 'de' || chave === 'ate' ? new Date(valor).toISOString() : valor.trim(),
        )
      }
    }
    params.set('page', String(page))
    params.set('size', String(size))
    return api.request<Pagina<EventoPublico>>(`/api/inventario/catalogo/eventos?${params}`)
  },
  detalhe: (id: string) => api.request<DetalheEvento>(`/api/inventario/catalogo/eventos/${id}`),
}

export const API_URL = import.meta.env.VITE_API_URL ?? 'http://localhost:8080'
