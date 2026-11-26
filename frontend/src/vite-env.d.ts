interface ImportMetaEnv {
  /** Base URL of the API Gateway, set at build time. */
  readonly VITE_API_URL?: string
}

interface ImportMeta {
  readonly env: ImportMetaEnv
}
