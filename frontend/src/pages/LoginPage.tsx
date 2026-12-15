import { useLocation } from 'react-router'
import { useAuth } from '../auth/context'

/** Navigation state that other pages pass to /login. */
export interface LoginPageState {
  /** Page to come back to after logging in. */
  returnTo?: string
  /** Set by the callback page when the login could not be completed. */
  loginFailed?: boolean
}

/** Starts login or registration, both on the pages of the identity provider. */
export function LoginPage() {
  const { login, register } = useAuth()
  const state = (useLocation().state ?? {}) as LoginPageState
  const returnTo = state.returnTo ?? '/'

  return (
    <section>
      <h1>Entrar</h1>
      {state.loginFailed && (
        <p role="alert" className="error">
          Não foi possível entrar. Tente novamente.
        </p>
      )}
      <p>Entre com seu e-mail e senha, ou crie uma conta para reservar e comprar ingressos.</p>
      <div className="actions">
        <button type="button" onClick={() => void login(returnTo)}>
          Entrar
        </button>
        <button type="button" className="secondary" onClick={() => void register(returnTo)}>
          Criar conta
        </button>
      </div>
    </section>
  )
}
