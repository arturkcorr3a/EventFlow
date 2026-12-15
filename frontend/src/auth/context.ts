import { createContext, useContext } from 'react'
import type { RequestOptions } from '../api/client'
import type { Papel } from './roles'

/** The authenticated person, as the SPA needs it. */
export interface AuthUser {
  name: string
  accessToken: string
  /** Platform roles of the current access token (US-14); only for showing what the user may use. */
  roles: Papel[]
}

export interface AuthContextValue {
  /** Null when there is no session; undefined while the session is being restored. */
  user: AuthUser | null | undefined
  /** Redirects to the identity provider's login page; comes back to returnTo. */
  login(returnTo?: string): Promise<void>
  /** Redirects to the identity provider's registration page; comes back to returnTo. */
  register(returnTo?: string): Promise<void>
  /** Hands the code of the callback URL to the IAM, which starts the session; returns where to go next. */
  completeLogin(): Promise<string>
  /**
   * Calls the API with the access token. On 401, renews the session once and repeats the call;
   * if the renewal fails, the session ends and the 401 is thrown.
   */
  authRequest<T>(path: string, options?: RequestOptions): Promise<T>
  /** Ends the session in the IAM and in the SPA, even if the IAM cannot be reached. */
  logout(): Promise<void>
}

export const AuthContext = createContext<AuthContextValue | null>(null)

/** Session of the SPA; available inside AuthProvider. */
export function useAuth(): AuthContextValue {
  const context = useContext(AuthContext)
  if (context === null) {
    throw new Error('useAuth must be used inside AuthProvider')
  }
  return context
}
