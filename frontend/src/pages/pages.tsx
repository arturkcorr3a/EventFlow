import { Link } from 'react-router'
import { PlaceholderPage } from './PlaceholderPage'

export function IngressosPage() {
  return <PlaceholderPage title="Meus ingressos" />
}

export function OrganizadorDashboardPage() {
  return <PlaceholderPage title="Painel do organizador" />
}

export function OperadorDashboardPage() {
  return <PlaceholderPage title="Painel do operador" />
}

export function AdminPage() {
  return <PlaceholderPage title="Administração" />
}

export function NotFoundPage() {
  return (
    <section>
      <h1>Página não encontrada</h1>
      <p>
        O endereço não corresponde a nenhuma página. <Link to="/">Voltar ao catálogo</Link>
      </p>
    </section>
  )
}
