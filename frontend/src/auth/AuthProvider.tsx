import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import type { ReactNode } from 'react'
import type { OidcClient } from 'oidc-client-ts'
import { ApiError, api } from '../api/client'
import type { HttpClient, RequestOptions } from '../api/client'
import { AuthContext } from './context'
import type { AuthUser } from './context'
import { safeReturnPath } from './returnPath'
import { rolesFromClaims } from './roles'

/** Kept in the state of the login request and read back by the callback. */
interface LoginState {
  returnTo: string
}

/** Answer of the IAM when a session starts or is renewed. */
interface SessaoResponse {
  accessToken: string
  expiresIn: number
}

/** The session as the SPA keeps it: in memory only. */
interface Session extends AuthUser {
  /** Epoch milliseconds after which the access token is no longer sent. */
  expiresAt: number
}

/** How long before the access token expires the SPA renews it. */
const RENEW_BEFORE_EXPIRY_MS = 30_000

const SESSAO_PATH = '/api/iam/sessao'

interface Props {
  oidcClient: OidcClient
  /** HTTP client of the gateway; the session routes are called with cookies. */
  http?: HttpClient
  /** Sends the browser to the identity provider; tests capture the URL instead. */
  navigate?: (url: string) => void
  children: ReactNode
}

/**
 * Session of the SPA (US-13). The IAM keeps the refresh token and identifies the session by an
 * HttpOnly cookie; the SPA keeps only the access token, in memory. On load, a renewal restores the
 * session; a timer renews it before the access token expires; a 401 on an API call renews it once.
 */
export function AuthProvider({
  oidcClient,
  http = api,
  navigate = (url) => window.location.assign(url),
  children,
}: Props) {
  const [session, setSession] = useState<Session | null | undefined>(undefined)
  const sessionRef = useRef<Session | null | undefined>(undefined)
  // Bumped by login and logout, so that a renewal started before them does not overwrite them.
  const epoch = useRef(0)
  const renewal = useRef<Promise<Session | null> | null>(null)

  const update = useCallback((next: Session | null) => {
    sessionRef.current = next
    setSession(next)
  }, [])

  const renew = useCallback((): Promise<Session | null> => {
    // Concurrent callers share one request: the IAM accepts each session cookie only once.
    renewal.current ??= requestRenewal().finally(() => {
      renewal.current = null
    })
    return renewal.current

    async function requestRenewal(): Promise<Session | null> {
      const startedAt = epoch.current
      // A 401 while a session existed may come from another tab that renewed first and already
      // holds the new cookie, which this tab shares; so one more attempt before giving up.
      const attempts = sessionRef.current ? 2 : 1
      for (let attempt = 1; attempt <= attempts; attempt++) {
        try {
          const answer = await http.request<SessaoResponse>(`${SESSAO_PATH}/renovacao`, {
            method: 'POST',
            credentials: 'include',
          })
          if (epoch.current !== startedAt) {
            return sessionRef.current ?? null
          }
          const next = toSession(answer)
          update(next)
          return next
        } catch (error) {
          const retry = error instanceof ApiError && error.status === 401 && attempt < attempts
          if (!retry) {
            break
          }
        }
      }
      if (epoch.current === startedAt) {
        update(null)
      }
      return sessionRef.current ?? null
    }
  }, [http, update])

  // Restores the session of a previous page load (or another tab) from the cookie.
  useEffect(() => {
    void renew()
  }, [renew])

  // Renews shortly before the access token expires, without any action of the user.
  useEffect(() => {
    if (!session) {
      return
    }
    const delay = Math.max(0, session.expiresAt - Date.now() - RENEW_BEFORE_EXPIRY_MS)
    const timer = setTimeout(() => void renew(), delay)
    return () => clearTimeout(timer)
  }, [session, renew])

  const login = useCallback(
    async (returnTo = '/') => {
      const request = await oidcClient.createSigninRequest({
        state: { returnTo } satisfies LoginState,
      })
      navigate(request.url)
    },
    [oidcClient, navigate],
  )

  const register = useCallback(
    async (returnTo = '/') => {
      // prompt=create opens the registration form of the provider (Keycloak) instead of login.
      const request = await oidcClient.createSigninRequest({
        state: { returnTo } satisfies LoginState,
        prompt: 'create',
      })
      navigate(request.url)
    },
    [oidcClient, navigate],
  )

  const completeLogin = useCallback(async () => {
    // Validates and consumes the state of this tab's login request (unknown state throws).
    const { state, response } = await oidcClient.readSigninResponseState(
      window.location.href,
      true,
    )
    if (response.error || !response.code) {
      throw new Error(`Login failed: ${response.error ?? 'no code'}`)
    }
    const answer = await http.request<SessaoResponse>(SESSAO_PATH, {
      method: 'POST',
      credentials: 'include',
      body: {
        code: response.code,
        codeVerifier: state.code_verifier,
        redirectUri: state.redirect_uri,
      },
    })
    epoch.current++
    update(toSession(answer))
    return safeReturnPath((state.data as LoginState | undefined)?.returnTo)
  }, [oidcClient, http, update])

  const logout = useCallback(async () => {
    epoch.current++
    update(null)
    try {
      await http.request(SESSAO_PATH, { method: 'DELETE', credentials: 'include' })
    } catch {
      // The session is over in this tab anyway; the IAM drops it when its cookie expires.
    }
  }, [http, update])

  const authRequest = useCallback(
    async <T,>(path: string, options: RequestOptions = {}): Promise<T> => {
      let current = sessionRef.current
      // An expired access token is never sent: renew first.
      if (!current || current.expiresAt <= Date.now()) {
        current = await renew()
      }
      if (!current) {
        throw new ApiError(401, undefined)
      }
      try {
        return await http.request<T>(path, withToken(options, current.accessToken))
      } catch (error) {
        if (!(error instanceof ApiError && error.status === 401)) {
          throw error
        }
        const renewed = await renew()
        if (!renewed) {
          throw error
        }
        return http.request<T>(path, withToken(options, renewed.accessToken))
      }
    },
    [http, renew],
  )

  const user = useMemo<AuthUser | null | undefined>(
    () =>
      session && { name: session.name, accessToken: session.accessToken, roles: session.roles },
    [session],
  )
  const value = useMemo(
    () => ({ user, login, register, completeLogin, authRequest, logout }),
    [user, login, register, completeLogin, authRequest, logout],
  )
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}

function withToken(options: RequestOptions, accessToken: string): RequestOptions {
  return { ...options, headers: { ...options.headers, Authorization: `Bearer ${accessToken}` } }
}

function toSession({ accessToken, expiresIn }: SessaoResponse): Session {
  const claims = claimsOf(accessToken)
  return {
    accessToken,
    expiresAt: Date.now() + expiresIn * 1000,
    name: nameFrom(claims),
    roles: rolesFromClaims(claims),
  }
}

/**
 * Claims of the access token. The signature is not checked: name and roles are only used for
 * display, and the services validate the token on every call.
 */
function claimsOf(accessToken: string): Record<string, unknown> {
  try {
    const payload = accessToken.split('.')[1].replace(/-/g, '+').replace(/_/g, '/')
    const bytes = Uint8Array.from(atob(payload), (char) => char.charCodeAt(0))
    const claims: unknown = JSON.parse(new TextDecoder().decode(bytes))
    return typeof claims === 'object' && claims !== null ? (claims as Record<string, unknown>) : {}
  } catch {
    return {}
  }
}

/** Name to show: the full name, else the username, else the e-mail. */
function nameFrom(claims: Record<string, unknown>): string {
  const name = [claims.name, claims.preferred_username, claims.email].find(
    (value) => typeof value === 'string' && value !== '',
  )
  return (name as string | undefined) ?? ''
}
