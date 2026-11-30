import { InMemoryWebStorage, User } from 'oidc-client-ts'
import type { INavigator, UserManager } from 'oidc-client-ts'
import { createUserManager } from '../auth/config'

/** Metadata of the eventflow realm, so tests never call the discovery endpoint. */
export const REALM_METADATA = {
  issuer: 'http://localhost:8180/realms/eventflow',
  authorization_endpoint: 'http://localhost:8180/realms/eventflow/protocol/openid-connect/auth',
  token_endpoint: 'http://localhost:8180/realms/eventflow/protocol/openid-connect/token',
  jwks_uri: 'http://localhost:8180/realms/eventflow/protocol/openid-connect/certs',
}

export interface TestAuth {
  userManager: UserManager
  /** URLs the SPA would have sent the browser to. */
  redirects: string[]
}

/** A real OIDC client with in-memory storage and a navigator that records the redirects. */
export function createTestAuth(): TestAuth {
  const redirects: string[] = []
  const navigator: INavigator = {
    async prepare() {
      return {
        async navigate({ url }) {
          redirects.push(url)
          return { url }
        },
        close() {},
      }
    },
    async callback() {},
  }
  const userManager = createUserManager({
    origin: 'http://localhost:5173',
    storage: new InMemoryWebStorage(),
    settings: { metadata: REALM_METADATA },
    redirectNavigator: navigator,
  })
  return { userManager, redirects }
}

/** Stores a session as if the user had logged in, valid for the given number of seconds. */
export async function signIn(
  userManager: UserManager,
  name = 'Ana Souza',
  expiresInSeconds = 300,
): Promise<void> {
  await userManager.storeUser(
    new User({
      access_token: 'access-token-of-ana',
      token_type: 'Bearer',
      profile: {
        sub: 'f3b1c3d2-0000-4000-8000-000000000001',
        iss: REALM_METADATA.issuer,
        aud: 'eventflow-spa',
        exp: 0,
        iat: 0,
        name,
        email: 'ana@example.com',
      },
      expires_at: Math.floor(Date.now() / 1000) + expiresInSeconds,
    }),
  )
}
