import { Link } from 'react-router'
import { PlaceholderPage } from './PlaceholderPage'

export function IngressosPage() {
  return <PlaceholderPage title="Meus ingressos" />
}

/** Hub of the administration areas; each one comes with its story (US-15, US-17, US-44). */
export function AdminPage() {
  return (
    <section>
      <h1>Administração</h1>
      <ul>
        <li>
          <Link to="/admin/organizadores">Organizadores</Link>
        </li>
        <li>
          <Link to="/admin/usuarios">Usuários</Link>
        </li>
        <li>
          <Link to="/admin/auditoria">Auditoria de credenciais</Link>
        </li>
        <li>
          <Link to="/admin/operacional">Painel operacional</Link>
        </li>
      </ul>
    </section>
  )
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
