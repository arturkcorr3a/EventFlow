import { useCallback, useEffect, useMemo, useState } from 'react'
import type { ReactNode } from 'react'
import type { User, UserManager } from 'oidc-client-ts'
import { AuthContext } from './context'
import type { AuthUser } from './context'
import { safeReturnPath } from './returnPath'

/** Kept in the state of the login request and read back by the callback. */
interface LoginState {
  returnTo: string
}

interface Props {
  userManager: UserManager
  children: ReactNode
}

/** Session of the SPA, kept by the OIDC client in the tab's storage. */
export function AuthProvider({ userManager, children }: Props) {
  const [user, setUser] = useState<AuthUser | null | undefined>(undefined)

  useEffect(() => {
    let active = true
    userManager.getUser().then((stored) => {
      // A login completed meanwhile (callback page) is newer than what was in storage.
      if (active) {
        setUser((current) => (current === undefined ? toAuthUser(stored) : current))
      }
    })
    const removeLoaded = userManager.events.addUserLoaded((loaded) => setUser(toAuthUser(loaded)))
    const removeExpired = userManager.events.addAccessTokenExpired(() => setUser(null))
    return () => {
      active = false
      removeLoaded()
      removeExpired()
    }
  }, [userManager])

  const login = useCallback(
    (returnTo = '/') =>
      userManager.signinRedirect({ state: { returnTo } satisfies LoginState }),
    [userManager],
  )

  const register = useCallback(
    (returnTo = '/') =>
      // prompt=create opens the registration form of the provider (Keycloak) instead of login.
      userManager.signinRedirect({ state: { returnTo } satisfies LoginState, prompt: 'create' }),
    [userManager],
  )

  const completeLogin = useCallback(async () => {
    const loaded = await userManager.signinRedirectCallback()
    setUser(toAuthUser(loaded))
    return safeReturnPath((loaded.state as LoginState | undefined)?.returnTo)
  }, [userManager])

  const value = useMemo(
    () => ({ user, login, register, completeLogin }),
    [user, login, register, completeLogin],
  )
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}

function toAuthUser(user: User | null): AuthUser | null {
  if (user === null || user.expired) {
    return null
  }
  const { name, preferred_username: username, email } = user.profile
  return { name: name ?? username ?? email ?? '', accessToken: user.access_token }
}
