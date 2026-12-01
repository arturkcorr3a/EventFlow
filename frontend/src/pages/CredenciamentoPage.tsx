import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { Link } from 'react-router'
import {
  ESTADO_LABELS,
  erroOrganizador,
  formatarCnpj,
  organizadoresApi,
} from '../api/organizadores'
import type { DadosSolicitacao, Solicitacao } from '../api/organizadores'
import { useAuth } from '../auth/context'
import { LoginRequired } from './organizador/LoginRequired'

const TITLE = 'Credenciamento de organizador'

type Loaded = { solicitacao: Solicitacao } | { none: true } | { failed: true }

const CAMPO_LABELS: Record<string, string> = {
  razaoSocial: 'Razão social',
  cnpj: 'CNPJ',
  contato: 'Contato',
}

/**
 * The producer asks to act as organizer (US-15): a form while there is no request, and the
 * situation of the request afterwards.
 */
export function CredenciamentoPage() {
  const { user, authRequest } = useAuth()
  const signedIn = user !== null && user !== undefined
  const [loaded, setLoaded] = useState<Loaded | null>(null)

  // Loads once per login, not on every token renewal, so a form being filled is kept.
  useEffect(() => {
    if (!signedIn) {
      return
    }
    let active = true
    organizadoresApi.minhaSolicitacao(authRequest).then(
      (solicitacao) => active && setLoaded({ solicitacao }),
      (error) =>
        active &&
        setLoaded(erroOrganizador(error).status === 404 ? { none: true } : { failed: true }),
    )
    return () => {
      active = false
    }
  }, [signedIn, authRequest])

  if (user === undefined) {
    return (
      <section>
        <h1>{TITLE}</h1>
        <p className="notice">Carregando…</p>
      </section>
    )
  }
  if (user === null) {
    return <LoginRequired title={TITLE} returnTo="/credenciamento" />
  }
  return (
    <section>
      <h1>{TITLE}</h1>
      {loaded === null && <p className="notice">Carregando…</p>}
      {loaded !== null && 'failed' in loaded && (
        <p role="alert" className="error">
          Não foi possível carregar a sua solicitação.
        </p>
      )}
      {loaded !== null && 'none' in loaded && (
        <SolicitacaoForm onSent={(solicitacao) => setLoaded({ solicitacao })} />
      )}
      {loaded !== null && 'solicitacao' in loaded && <Situacao solicitacao={loaded.solicitacao} />}
    </section>
  )
}

function SolicitacaoForm({ onSent }: { onSent: (solicitacao: Solicitacao) => void }) {
  const { authRequest } = useAuth()
  const [dados, setDados] = useState<DadosSolicitacao>({ razaoSocial: '', cnpj: '', contato: '' })
  const [sending, setSending] = useState(false)
  const [error, setError] = useState<string | null>(null)

  async function send(event: FormEvent) {
    event.preventDefault()
    setSending(true)
    setError(null)
    try {
      onSent(await organizadoresApi.solicitar(authRequest, dados))
    } catch (failure) {
      const info = erroOrganizador(failure)
      if (info.codigo === 'SOLICITACAO_EXISTENTE') {
        // Sent from another tab: show the request that already exists.
        try {
          onSent(await organizadoresApi.minhaSolicitacao(authRequest))
          return
        } catch {
          // Falls through to the message below.
        }
      }
      setError(mensagemDeErro(info.codigo, info.campos))
    } finally {
      setSending(false)
    }
  }

  const field = (name: keyof DadosSolicitacao) => ({
    value: dados[name],
    onChange: (event: { target: { value: string } }) =>
      setDados((current) => ({ ...current, [name]: event.target.value })),
  })

  return (
    <form onSubmit={(event) => void send(event)}>
      <p>
        Produtoras credenciadas podem cadastrar e publicar eventos. Envie os dados da empresa; um
        administrador vai analisar a solicitação.
      </p>
      <p>
        <label>
          Razão social
          <br />
          <input name="razaoSocial" required maxLength={200} {...field('razaoSocial')} />
        </label>
      </p>
      <p>
        <label>
          CNPJ
          <br />
          <input
            name="cnpj"
            required
            placeholder="12.345.678/0001-95"
            maxLength={18}
            {...field('cnpj')}
          />
        </label>
      </p>
      <p>
        <label>
          Contato (e-mail ou telefone)
          <br />
          <input name="contato" required maxLength={200} {...field('contato')} />
        </label>
      </p>
      {error !== null && (
        <p role="alert" className="error">
          {error}
        </p>
      )}
      <div className="actions">
        <button type="submit" disabled={sending}>
          {sending ? 'Enviando…' : 'Solicitar credenciamento'}
        </button>
      </div>
    </form>
  )
}

function mensagemDeErro(codigo: string | undefined, campos: string[]): string {
  switch (codigo) {
    case 'CNPJ_INVALIDO':
      return 'CNPJ inválido. Confira os dígitos.'
    case 'CNPJ_DUPLICADO':
      return 'Este CNPJ já tem uma solicitação de credenciamento.'
    case 'SOLICITACAO_EXISTENTE':
      return 'Você já tem uma solicitação de credenciamento.'
    case 'SOLICITACAO_INVALIDA':
      return `Confira os campos: ${campos.map((campo) => CAMPO_LABELS[campo] ?? campo).join(', ')}. Todos são obrigatórios, com até 200 caracteres.`
    default:
      return 'Não foi possível enviar a solicitação. Tente novamente.'
  }
}

function Situacao({ solicitacao }: { solicitacao: Solicitacao }) {
  return (
    <>
      <dl className="details">
        <dt>Razão social</dt>
        <dd>{solicitacao.razaoSocial}</dd>
        <dt>CNPJ</dt>
        <dd>{formatarCnpj(solicitacao.cnpj)}</dd>
        <dt>Contato</dt>
        <dd>{solicitacao.contato}</dd>
        <dt>Situação</dt>
        <dd>
          <strong>{ESTADO_LABELS[solicitacao.estado]}</strong>
        </dd>
        <dt>Solicitada em</dt>
        <dd>{new Date(solicitacao.solicitadoEm).toLocaleDateString('pt-BR')}</dd>
      </dl>
      {solicitacao.estado === 'PENDENTE' && (
        <p className="notice">Sua solicitação está em análise por um administrador.</p>
      )}
      {solicitacao.estado === 'APROVADO' && (
        <p>
          Sua produtora foi aprovada. O acesso de organizador fica disponível em alguns minutos ou
          ao entrar de novo. <Link to="/organizador/eventos">Ir para Meus eventos</Link>
        </p>
      )}
      {solicitacao.estado === 'SUSPENSO' && (
        <p className="error">
          O credenciamento da sua produtora está suspenso, e ela não pode publicar eventos. Fale com
          a administração da plataforma.
        </p>
      )}
    </>
  )
}
