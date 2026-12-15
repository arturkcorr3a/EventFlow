import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { RouterProvider, createBrowserRouter } from 'react-router'
import { routes } from './app/routes'
import { AuthProvider } from './auth/AuthProvider'
import { createOidcClient } from './auth/config'
import './index.css'

const router = createBrowserRouter(routes)
const oidcClient = createOidcClient()

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <AuthProvider oidcClient={oidcClient}>
      <RouterProvider router={router} />
    </AuthProvider>
  </StrictMode>,
)
