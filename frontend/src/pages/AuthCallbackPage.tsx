import { useEffect, useRef } from 'react'
import { useNavigate } from 'react-router'
import { useAuth } from '../auth/context'
import type { LoginPageState } from './LoginPage'

/** Where the identity provider sends the browser back to; finishes the login and moves on. */
export function AuthCallbackPage() {
  const { completeLogin } = useAuth()
  const navigate = useNavigate()
  // The code can be exchanged only once; StrictMode runs effects twice in development.
  const started = useRef(false)

  useEffect(() => {
    if (started.current) {
      return
    }
    started.current = true
    const failed: LoginPageState = { loginFailed: true }
    completeLogin().then(
      (returnTo) => navigate(returnTo, { replace: true }),
      () => navigate('/login', { replace: true, state: failed }),
    )
  }, [completeLogin, navigate])

  return (
    <section>
      <h1>Entrando</h1>
      <p className="notice">Concluindo o login…</p>
    </section>
  )
}
