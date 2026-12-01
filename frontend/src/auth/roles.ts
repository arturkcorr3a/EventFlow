import type { AuthUser } from './context'

/** Roles of the platform, as the realm puts them in the access token. */
export const PAPEIS = ['CLIENTE', 'ORGANIZADOR', 'OPERADOR', 'ADMIN'] as const
export type Papel = (typeof PAPEIS)[number]

/**
 * Path prefixes of the pages of each role (US-14). A page under a prefix is protected as soon as
 * its route exists, with no change here.
 */
const PROTECTED_PREFIXES: [string, Papel][] = [
  ['/admin', 'ADMIN'],
  ['/organizador', 'ORGANIZADOR'],
  ['/operador', 'OPERADOR'],
]

/** Role a path requires, or null when anyone may open it. `/organizadores` is not `/organizador`. */
export function requiredRole(pathname: string): Papel | null {
  const match = PROTECTED_PREFIXES.find(
    ([prefix]) => pathname === prefix || pathname.startsWith(`${prefix}/`),
  )
  return match ? match[1] : null
}

/** Whether the user may open the path. No role stands in for another. */
export function canAccess(user: AuthUser | null | undefined, pathname: string): boolean {
  const role = requiredRole(pathname)
  return role === null || (user?.roles.includes(role) ?? false)
}

/** Platform roles in `realm_access.roles` of the decoded claims; technical roles are dropped. */
export function rolesFromClaims(claims: Record<string, unknown>): Papel[] {
  const access = claims.realm_access as { roles?: unknown } | undefined
  const roles = Array.isArray(access?.roles) ? (access.roles as unknown[]) : []
  return PAPEIS.filter((papel) => roles.includes(papel))
}
