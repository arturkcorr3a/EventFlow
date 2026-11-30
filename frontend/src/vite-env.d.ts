interface ImportMetaEnv {
  /** Base URL of the API Gateway, set at build time. */
  readonly VITE_API_URL?: string
  /** Keycloak realm that authenticates the users (OIDC issuer), set at build time. */
  readonly VITE_OIDC_AUTHORITY?: string
  /** Public client of the SPA in that realm, set at build time. */
  readonly VITE_OIDC_CLIENT_ID?: string
}

interface ImportMeta {
  readonly env: ImportMetaEnv
}
