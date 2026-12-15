import { useAuth } from '../../auth/context'

/** Invitation shown to a visitor without a session; it makes no call to the API. */
export function LoginRequired({ title, returnTo }: { title: string; returnTo: string }) {
  const { login } = useAuth()
  return (
    <section>
      <h1>{title}</h1>
      <p>Entre na sua conta para continuar.</p>
      <button type="button" onClick={() => void login(returnTo)}>
        Entrar
      </button>
    </section>
  )
}
