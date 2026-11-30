import { render } from '@testing-library/react'
import { RouterProvider, createMemoryRouter } from 'react-router'
import { routes } from '../app/routes'
import { AuthProvider } from '../auth/AuthProvider'
import { createTestAuth } from './auth'
import type { TestAuth } from './auth'

/** Renders the SPA at the given path, with a test OIDC client unless one is given. */
export function renderApp(path: string, auth: TestAuth = createTestAuth()) {
  const router = createMemoryRouter(routes, { initialEntries: [path] })
  render(
    <AuthProvider userManager={auth.userManager}>
      <RouterProvider router={router} />
    </AuthProvider>,
  )
  return { router, ...auth }
}
