import { useEffect, useState } from 'react'
import { useParams } from 'react-router'
import { api } from '../api/client'
import { useAuth } from '../auth/context'

/** One place of a reservation. assentoId is null in a standing sector. */
export interface ReservaItem {
  setorId: string
  loteId: string
  assentoId: string | null
  precoUnitario: number
}

/** Response of GET /api/inventario/reservas/{id}. */
export interface Reserva {
  id: string
  eventoId: string
  estado: 'ATIVA' | 'CONFIRMADA' | 'EXPIRADA' | 'CANCELADA'
  criadaEm: string
  expiraEm: string
  encerradaEm: string | null
  valorTotal: number
  itens: ReservaItem[]
}

/** Result of loading a reservation for a given id and access token. */
type Loaded = { key: string; reserva: Reserva } | { key: string; failed: true }

/** The temporary reservation of the customer, with the time left to pay (US-24). */
export function ReservaPage() {
  const { reservaId } = useParams()
  const { user, login } = useAuth()
  const accessToken = user?.accessToken
  const key = `${reservaId}:${accessToken}`
  const [loaded, setLoaded] = useState<Loaded | null>(null)

  useEffect(() => {
    if (accessToken === undefined || reservaId === undefined) {
      return
    }
    let active = true
    api
      .request<Reserva>(`/api/inventario/reservas/${reservaId}`, {
        headers: { Authorization: `Bearer ${accessToken}` },
      })
      .then(
        (reserva) => active && setLoaded({ key, reserva }),
        () => active && setLoaded({ key, failed: true }),
      )
    return () => {
      active = false
    }
  }, [accessToken, reservaId, key])

  if (user === null) {
    return (
      <section>
        <h1>Sua reserva</h1>
        <p>Entre na sua conta para ver a sua reserva.</p>
        <button type="button" onClick={() => void login(`/reservas/${reservaId}`)}>
          Entrar
        </button>
      </section>
    )
  }

  // A result loaded for another reservation or token (or none yet) is still loading for this one.
  const current = loaded?.key === key ? loaded : null
  return (
    <section>
      <h1>Sua reserva</h1>
      {current === null && <p className="notice">Carregando…</p>}
      {current !== null && 'failed' in current && (
        <p role="alert" className="error">
          Não foi possível carregar a reserva.
        </p>
      )}
      {current !== null && 'reserva' in current && accessToken !== undefined && (
        <ReservaDetails initial={current.reserva} accessToken={accessToken} />
      )}
    </section>
  )
}

interface DetailsProps {
  initial: Reserva
  accessToken: string
}

function ReservaDetails({ initial, accessToken }: DetailsProps) {
  const [reserva, setReserva] = useState(initial)
  const [cancelling, setCancelling] = useState(false)
  const [cancelFailed, setCancelFailed] = useState(false)
  const remaining = useSecondsUntil(reserva.expiraEm)
  const expired =
    reserva.estado === 'EXPIRADA' || (reserva.estado === 'ATIVA' && remaining === 0)
  const open = reserva.estado === 'ATIVA' && !expired

  // US-25: the customer gives the places up before paying.
  function cancel() {
    setCancelling(true)
    setCancelFailed(false)
    api
      .request<Reserva>(`/api/inventario/reservas/${reserva.id}/cancelamento`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${accessToken}` },
      })
      .then(setReserva, () => setCancelFailed(true))
      .finally(() => setCancelling(false))
  }

  return (
    <>
      {expired && <p role="status">Reserva expirada. Os lugares voltaram à venda.</p>}
      {reserva.estado === 'CANCELADA' && (
        <p role="status">Reserva cancelada. Os lugares voltaram à venda.</p>
      )}
      {open && (
        <p>
          Tempo restante para pagar: <strong role="timer">{formatSeconds(remaining)}</strong>
        </p>
      )}
      {cancelFailed && (
        <p role="alert" className="error">
          Não foi possível cancelar a reserva.
        </p>
      )}
      {open && (
        <button type="button" onClick={cancel} disabled={cancelling}>
          Desistir da reserva
        </button>
      )}
      <dl className="details">
        <dt>Lugares</dt>
        <dd>{reserva.itens.length}</dd>
        <dt>Valor total</dt>
        <dd>{formatCurrency(reserva.valorTotal)}</dd>
      </dl>
    </>
  )
}

/**
 * Whole seconds left until the instant, recomputed every second from the clock (not from a local
 * counter, which would drift while the tab is in the background). Never negative.
 */
function useSecondsUntil(instant: string): number {
  const [now, setNow] = useState(() => Date.now())
  useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), 1000)
    return () => clearInterval(timer)
  }, [])
  return Math.max(0, Math.ceil((Date.parse(instant) - now) / 1000))
}

/** 545 → "09:05". */
function formatSeconds(total: number): string {
  const minutes = Math.floor(total / 60)
  const seconds = total % 60
  return `${String(minutes).padStart(2, '0')}:${String(seconds).padStart(2, '0')}`
}

function formatCurrency(value: number): string {
  return value.toLocaleString('pt-BR', { style: 'currency', currency: 'BRL' })
}
