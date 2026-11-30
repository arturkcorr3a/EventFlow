import { createContext, useContext } from 'react'

/** The authenticated person, as the SPA needs it. */
export interface AuthUser {
  name: string
  accessToken: string
}

export interface AuthContextValue {
  /** Null when there is no session or the access token has expired; undefined while loading. */
  user: AuthUser | null | undefined
  /** Redirects to the identity provider's login page; comes back to returnTo. */
  login(returnTo?: string): Promise<void>
  /** Redirects to the identity provider's registration page; comes back to returnTo. */
  register(returnTo?: string): Promise<void>
  /** Exchanges the code of the callback URL for tokens and returns where to go next. */
  completeLogin(): Promise<string>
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
