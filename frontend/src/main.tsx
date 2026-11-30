import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { RouterProvider, createBrowserRouter } from 'react-router'
import { routes } from './app/routes'
import { AuthProvider } from './auth/AuthProvider'
import { createUserManager } from './auth/config'
import './index.css'

const router = createBrowserRouter(routes)
const userManager = createUserManager()

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <AuthProvider userManager={userManager}>
      <RouterProvider router={router} />
    </AuthProvider>
  </StrictMode>,
)
