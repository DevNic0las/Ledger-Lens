package com.github.devnic0las.ledgerlens.security;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A credencial da demo não tem default: ausente ou em branco derruba a subida.
 *
 * <p>Este teste é de unidade puro de propósito — não precisa de Spring nem de banco, e o que
 * ele prova é justamente a regra que impede publicar a API com credencial vazia ou previsível.
 */
class DemoCredentialsTest {

  @Test
  void aceitaCredencialValida() {
    var credentials = new DemoCredentials("demo", "demo");

    assertEquals("demo", credentials.username());
    assertEquals("demo", credentials.password());
  }

  @Test
  void recusaUsuarioAusente() {
    var exception = assertThrows(IllegalStateException.class,
            () -> new DemoCredentials(null, "senha"));

    assertTrue(exception.getMessage().contains("DEMO_USER"), exception.getMessage());
  }

  @Test
  void recusaSenhaAusente() {
    var exception = assertThrows(IllegalStateException.class,
            () -> new DemoCredentials("demo", null));

    assertTrue(exception.getMessage().contains("DEMO_PASSWORD"), exception.getMessage());
  }

  @Test
  void recusaUsuarioEmBranco() {
    var exception = assertThrows(IllegalStateException.class,
            () -> new DemoCredentials("   ", "senha"));

    assertTrue(exception.getMessage().contains("DEMO_USER"), exception.getMessage());
  }

  @Test
  void recusaSenhaEmBranco() {
    assertThrows(IllegalStateException.class, () -> new DemoCredentials("demo", ""));
  }

  /** Credencial de 1-2 caracteres é praticamente adivinhável: também falha na subida. */
  @Test
  void recusaCredencialCurtaDemais() {
    assertThrows(IllegalStateException.class, () -> new DemoCredentials("ab", "demo"));
    assertThrows(IllegalStateException.class, () -> new DemoCredentials("demo", "ab"));
  }
}
