import { OidcClient, WebStorageStateStore } from 'oidc-client-ts'
import type { OidcClientSettings } from 'oidc-client-ts'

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
  /** Where pending login requests (state and PKCE verifier) live; the tab's sessionStorage by default. */
  storage?: Storage
  /** Extra settings, such as fixed provider metadata in tests. */
  settings?: Partial<OidcClientSettings>
}

/**
 * OIDC client of the SPA: builds the authorization request of the code flow with PKCE (S256), as a
 * public client, and reads the callback. The code is redeemed by the IAM, not here (US-13), so
 * tokens never reach the browser storage.
 */
export function createOidcClient({
  origin = window.location.origin,
  storage = window.sessionStorage,
  settings,
}: Options = {}): OidcClient {
  return new OidcClient({
    authority: oidcConfig.authority,
    client_id: oidcConfig.clientId,
    redirect_uri: origin + CALLBACK_PATH,
    response_type: 'code',
    scope: 'openid profile email',
    stateStore: new WebStorageStateStore({ store: storage }),
    ...settings,
  })
}
