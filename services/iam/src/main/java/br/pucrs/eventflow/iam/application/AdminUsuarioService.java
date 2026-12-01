package br.pucrs.eventflow.iam.application;

import br.pucrs.eventflow.iam.domain.ContaUsuario;
import br.pucrs.eventflow.iam.domain.EstadoUsuario;
import br.pucrs.eventflow.iam.domain.GestaoConta;
import br.pucrs.eventflow.iam.domain.Papel;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * The Admin's management of the accounts (US-16): search, the OPERADOR and ADMIN roles, and
 * blocking.
 *
 * <p>The identity provider owns the accounts and their roles, so it is changed first; the state of
 * the local profile, a copy, is stored after. If storing fails, the account goes back to how it was
 * in the provider (design D4 and D5 of US-16).
 */
@Service
public class AdminUsuarioService {

  private static final Logger LOG = LoggerFactory.getLogger(AdminUsuarioService.class);

  private final UserDirectory directory;
  private final RoleAdmin roleAdmin;
  private final UsuarioRepository usuarios;

  /** Creates the use case over the accounts and roles of the provider and the local profiles. */
  public AdminUsuarioService(
      UserDirectory directory, RoleAdmin roleAdmin, UsuarioRepository usuarios) {
    this.directory = directory;
    this.roleAdmin = roleAdmin;
    this.usuarios = usuarios;
  }

  /** A page of the accounts matching {@code busca} (every account when blank). */
  public Pagina<ContaUsuario> buscar(String busca, int page, int size) {
    long total = directory.count(busca);
    // A page far past the end must not overflow into a negative offset.
    int first = (int) Math.min((long) page * size, Integer.MAX_VALUE);
    List<ContaUsuario> itens = total == 0 ? List.of() : directory.search(busca, first, size);
    return new Pagina<>(itens, total, page, size);
  }

  /** Gives OPERADOR or ADMIN to the account; {@code autor} is the account of the Admin. */
  public void atribuirPapel(UUID autor, UUID conta, Papel papel) {
    GestaoConta.checkRoleChange(autor, conta, papel, true);
    requireAccount(conta);
    roleAdmin.grant(conta, papel);
    LOG.info("Role {} given to account {} by {}", papel, conta, autor);
  }

  /** Takes OPERADOR or ADMIN from the account; an Admin never takes ADMIN from themselves. */
  public void removerPapel(UUID autor, UUID conta, Papel papel) {
    GestaoConta.checkRoleChange(autor, conta, papel, false);
    requireAccount(conta);
    roleAdmin.revoke(conta, papel);
    LOG.info("Role {} taken from account {} by {}", papel, conta, autor);
  }

  /**
   * Disables the account and ends its sessions in the provider, then marks the profile, if any, as
   * blocked. An Admin never blocks themselves.
   */
  public void bloquear(UUID autor, UUID conta) {
    GestaoConta.checkBlock(autor, conta);
    requireAccount(conta);
    directory.setEnabled(conta, false);
    directory.logout(conta);
    store(conta, EstadoUsuario.BLOQUEADO);
    LOG.info("Account {} blocked by {}", conta, autor);
  }

  /** Enables the account in the provider, then marks the profile, if any, as active. */
  public void desbloquear(UUID autor, UUID conta) {
    requireAccount(conta);
    directory.setEnabled(conta, true);
    store(conta, EstadoUsuario.ATIVO);
    LOG.info("Account {} unblocked by {}", conta, autor);
  }

  private void requireAccount(UUID conta) {
    if (directory.find(conta).isEmpty()) {
      throw new UsuarioNaoEncontradoException("No account " + conta);
    }
  }

  /** Stores the state; if that fails, the account goes back to the other state in the provider. */
  private void store(UUID conta, EstadoUsuario estado) {
    try {
      usuarios.updateEstado(conta, estado);
    } catch (RuntimeException e) {
      boolean enabledBefore = estado == EstadoUsuario.BLOQUEADO;
      try {
        directory.setEnabled(conta, enabledBefore);
      } catch (RuntimeException compensation) {
        LOG.error(
            "Account {} may be {} in Keycloak while its profile was not stored as {}; repeat the"
                + " action",
            conta,
            enabledBefore ? "disabled" : "enabled",
            estado,
            compensation);
      }
      throw e;
    }
  }
}
