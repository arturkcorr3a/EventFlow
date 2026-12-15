import { api } from './client'

export type TipoSetor = 'PISTA' | 'NUMERADO'

/** A sector as the API returns it. */
export interface SetorDoMapa {
  id: string
  nome: string
  tipo: TipoSetor
  capacidade: number
  filas: { rotulo: string; assentos: number }[]
}

/** A sector as the API accepts it: pista, grid or explicit rows. */
export interface SetorRequest {
  nome: string
  tipo: TipoSetor
  capacidade?: number
  grade?: { filas: number; assentosPorFila: number }
  filas?: { rotulo: string; assentos: number }[]
}

export interface MapaRequest {
  setores: SetorRequest[]
}

const path = (id: string) => `/api/inventario/organizador/eventos/${id}/mapa`

function auth(token: string) {
  return { Authorization: `Bearer ${token}` }
}

/** Calls of the seat map of an event. */
export const mapaApi = {
  consultar: (token: string, eventoId: string) =>
    api.request<{ setores: SetorDoMapa[] }>(path(eventoId), { headers: auth(token) }),
  definir: (token: string, eventoId: string, mapa: MapaRequest) =>
    api.request<{ setores: SetorDoMapa[] }>(path(eventoId), {
      method: 'PUT',
      body: mapa,
      headers: auth(token),
    }),
}
