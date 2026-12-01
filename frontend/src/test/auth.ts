import { InMemoryWebStorage } from 'oidc-client-ts'
import type { OidcClient } from 'oidc-client-ts'
import { createHttpClient } from '../api/client'
import type { HttpClient } from '../api/client'
import { createOidcClient } from '../auth/config'

/** Metadata of the eventflow realm, so tests never call the discovery endpoint. */
export const REALM_METADATA = {
  issuer: 'http://localhost:8180/realms/eventflow',
  authorization_endpoint: 'http://localhost:8180/realms/eventflow/protocol/openid-connect/auth',
  token_endpoint: 'http://localhost:8180/realms/eventflow/protocol/openid-connect/token',
  jwks_uri: 'http://localhost:8180/realms/eventflow/protocol/openid-connect/certs',
}

/** The authorization code the fake IAM accepts. */
export const VALID_CODE = 'valid-code'

/** The platform roles: the default user of the tests has all of them. */
export const ALL_ROLES = ['CLIENTE', 'ORGANIZADOR', 'OPERADOR', 'ADMIN']

/** A call received by the fake gateway. */
export interface Call {
  method: string
  path: string
  init: RequestInit
}

/**
 * The session routes of the IAM, as the browser sees them: the session cookie is the
 * {@link FakeIam.sessionActive} flag. Other routes answer from {@link FakeIam.routes}.
 */
export interface FakeIam {
  /** Whether the browser holds a valid session cookie. */
  sessionActive: boolean
  name: string
  /** Realm roles put in the next access tokens; a test may change them, as an admin would. */
  roles: string[]
  /** Validity, in seconds, of the next access tokens issued; 300 once the list is empty. */
  nextExpiresIn: number[]
  /** Access tokens issued so far, the last one being the current. */
  issued: string[]
  /** Access tokens the API refuses with 401 (as if expired). */
  rejected: Set<string>
  /** The logout call fails as if the network were down. */
  logoutUnreachable: boolean
  /** Answers of other routes, by "METHOD /path". */
  routes: Record<string, (call: Call) => Response | Promise<Response>>
  calls: Call[]
}

export interface TestAuth {
  oidcClient: OidcClient
  /** URLs the SPA would have sent the browser to. */
  redirects: string[]
  navigate: (url: string) => void
  /** HTTP client of the gateway, backed by the fake IAM. */
  http: HttpClient
  iam: FakeIam
}

interface Options {
  /** The browser already has a session cookie (a reload, or another tab logged in). */
  session?: boolean
  name?: string
  /** Realm roles of the user; all the platform roles by default, so page tests pass the guard. */
  roles?: string[]
  /** Storage of pending login requests; in memory by default. */
  storage?: Storage
}

/** A real OIDC client, a navigator that records the redirects and a fake IAM behind the gateway. */
export function createTestAuth({
  session = false,
  name = 'Ana Souza',
  roles = ALL_ROLES,
  storage = new InMemoryWebStorage(),
}: Options = {}): TestAuth {
  const redirects: string[] = []
  const iam: FakeIam = {
    sessionActive: session,
    name,
    roles,
    nextExpiresIn: [],
    issued: [],
    rejected: new Set(),
    logoutUnreachable: false,
    routes: {},
    calls: [],
  }
  const oidcClient = createOidcClient({
    origin: 'http://localhost:5173',
    storage,
    settings: { metadata: REALM_METADATA },
  })
  const http = createHttpClient('http://gateway.test', (input, init = {}) =>
    fakeGateway(iam, String(input), init),
  )
  return { oidcClient, redirects, navigate: (url) => redirects.push(url), http, iam }
}

/** Calls received for the given method and path. */
export function callsTo(iam: FakeIam, method: string, path: string): Call[] {
  return iam.calls.filter((call) => call.method === method && call.path === path)
}

/** Value of the Authorization header of a call. */
export function authorizationOf(call: Call): string | undefined {
  return (call.init.headers as Record<string, string> | undefined)?.Authorization
}

async function fakeGateway(iam: FakeIam, url: string, init: RequestInit): Promise<Response> {
  const path = new URL(url).pathname
  const call = { method: init.method ?? 'GET', path, init }
  iam.calls.push(call)
  switch (`${call.method} ${path}`) {
    case 'POST /api/iam/sessao': {
      const body = JSON.parse(String(init.body)) as { code?: string; codeVerifier?: string }
      if (body.code !== VALID_CODE || !body.codeVerifier) {
        return json(401, { detail: 'Invalid authorization code' })
      }
      iam.sessionActive = true
      return issue(iam)
    }
    case 'POST /api/iam/sessao/renovacao':
      return iam.sessionActive ? issue(iam) : json(401, { detail: 'Invalid session' })
    case 'DELETE /api/iam/sessao':
      if (iam.logoutUnreachable) {
        throw new TypeError('Failed to fetch')
      }
      iam.sessionActive = false
      return new Response(null, { status: 204 })
    default: {
      const route = iam.routes[`${call.method} ${path}`]
      return route ? route(call) : json(404, {})
    }
  }
}

function issue(iam: FakeIam): Response {
  const accessToken = fakeAccessToken(iam.name, iam.issued.length + 1, iam.roles)
  iam.issued.push(accessToken)
  return json(200, { accessToken, expiresIn: iam.nextExpiresIn.shift() ?? 300 })
}

/** First access token the fake IAM issues to Ana Souza, the default user of the tests. */
export const ANA_ACCESS_TOKEN = fakeAccessToken('Ana Souza', 1)

/** An unsigned JWT with the claims the SPA reads; each serial number gives another token. */
export function fakeAccessToken(name: string, serial: number, roles: string[] = ALL_ROLES): string {
  const encode = (value: object) =>
    btoa(String.fromCharCode(...new TextEncoder().encode(JSON.stringify(value))))
      .replace(/\+/g, '-')
      .replace(/\//g, '_')
      .replace(/=+$/, '')
  return [
    encode({ alg: 'none' }),
    encode({
      sub: 'ana',
      name,
      email: 'ana@example.com',
      jti: `token-${serial}`,
      realm_access: { roles },
    }),
    'signature',
  ].join('.')
}

function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  })
}
