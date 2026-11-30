import { UserManager, WebStorageStateStore } from 'oidc-client-ts'
import type { INavigator, UserManagerSettings } from 'oidc-client-ts'

/** Realm of the identity provider and public client of the SPA, defined at build time. */
export const oidcConfig = {
  authority: import.meta.env.VITE_OIDC_AUTHORITY ?? 'http://localhost:8180/realms/eventflow',
  clientId: import.meta.env.VITE_OIDC_CLIENT_ID ?? 'eventflow-spa',
}

/** Path the identity provider redirects to after login or registration. */
export const CALLBACK_PATH = '/auth/callback'

interface Options {
  /** Origin of the SPA, used to build the redirect URI. */
  origin?: string
  /** Where tokens and pending login requests live; the tab's sessionStorage by default. */
  storage?: Storage
  /** Extra settings, such as fixed provider metadata in tests. */
  settings?: Partial<UserManagerSettings>
  /** How the browser is sent to the provider; tests capture the URL instead. */
  redirectNavigator?: INavigator
}

/**
 * OIDC client of the SPA: authorization code flow with PKCE (S256), as a public client.
 * Renewing the access token is not done here (US-13); an expired session ends.
 */
export function createUserManager({
  origin = window.location.origin,
  storage = window.sessionStorage,
  settings,
  redirectNavigator,
}: Options = {}): UserManager {
  const store = new WebStorageStateStore({ store: storage })
  return new UserManager(
    {
      authority: oidcConfig.authority,
      client_id: oidcConfig.clientId,
      redirect_uri: origin + CALLBACK_PATH,
      response_type: 'code',
      scope: 'openid profile email',
      automaticSilentRenew: false,
      monitorSession: false,
      userStore: store,
      stateStore: store,
      ...settings,
    },
    redirectNavigator,
  )
}
