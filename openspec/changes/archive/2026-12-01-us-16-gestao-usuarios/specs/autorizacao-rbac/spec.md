# Spec Delta

## MODIFIED Requirements

### Requirement: Hub de administração
A página `/admin` ("Administração") DEVE (MUST) oferecer links para as áreas de administração: "Organizadores" (`/admin/organizadores`), "Usuários" (`/admin/usuarios`) e "Auditoria de credenciais" (`/admin/auditoria`).

#### Scenario: Admin abre a administração
- **QUANDO** um usuário com o papel `ADMIN` abre `/admin`
- **ENTÃO** a página "Administração" exibe o link "Organizadores" para `/admin/organizadores`, o link "Usuários" para `/admin/usuarios` e o link "Auditoria de credenciais" para `/admin/auditoria`
