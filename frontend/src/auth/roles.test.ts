import { describe, expect, it } from 'vitest'
import { canAccess, requiredRole, rolesFromClaims } from './roles'

describe('rolesFromClaims', () => {
  it('keeps only the platform roles of realm_access', () => {
    const claims = {
      realm_access: { roles: ['offline_access', 'ORGANIZADOR', 'default-roles-eventflow', 'CLIENTE'] },
    }

    expect(rolesFromClaims(claims)).toEqual(['CLIENTE', 'ORGANIZADOR'])
  })

  it.each([[{}], [{ realm_access: 'x' }], [{ realm_access: { roles: 'ADMIN' } }]])(
    'a token without a list of roles has none: %j',
    (claims) => {
      expect(rolesFromClaims(claims)).toEqual([])
    },
  )
})

describe('requiredRole', () => {
  it.each([
    ['/admin', 'ADMIN'],
    ['/admin/organizadores', 'ADMIN'],
    ['/organizador', 'ORGANIZADOR'],
    ['/organizador/eventos/ev-1/lotes', 'ORGANIZADOR'],
    ['/operador', 'OPERADOR'],
    ['/organizadores-parceiros', null],
    ['/administracao', null],
    ['/', null],
    ['/meus-ingressos', null],
  ])('%s → %s', (path, role) => {
    expect(requiredRole(path)).toBe(role)
  })
})

describe('canAccess', () => {
  const user = (roles: ('CLIENTE' | 'ORGANIZADOR' | 'OPERADOR' | 'ADMIN')[]) => ({
    name: 'Ana',
    accessToken: 't',
    roles,
  })

  it('needs exactly the role of the prefix: ADMIN does not stand in for OPERADOR', () => {
    expect(canAccess(user(['ADMIN']), '/operador')).toBe(false)
    expect(canAccess(user(['ADMIN']), '/admin')).toBe(true)
  })

  it('without a session, only paths without a role', () => {
    expect(canAccess(null, '/')).toBe(true)
    expect(canAccess(null, '/admin')).toBe(false)
    expect(canAccess(undefined, '/organizador')).toBe(false)
  })
})
