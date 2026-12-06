package com.github.devnic0las.ledgerlens.security;

/**
 * Credenciais do usuário único da demo, vindas do ambiente.
 *
 * <p>Não há valor padrão: o perfil de produção (e o padrão, que é o que o Render roda) falha
 * na subida se {@code DEMO_USER} ou {@code DEMO_PASSWORD} faltarem. Um default silencioso
 * seria a forma mais fácil de publicar a API com {@code admin/admin} — o erro na subida é
 * preferível a um ambiente no ar com credencial previsível.
 *
 * <p>Os testes fornecem {@code demo}/{@code demo} por {@code src/test/resources/application.properties}.
 */
public record DemoCredentials(String username, String password) {

  /** Mesmos limites do {@code @NotBlank} para não aceitar credencial em branco. */
  private static final int MIN_LENGTH = 3;

  public DemoCredentials {
    if (username == null || username.isBlank() || password == null || password.isBlank()) {
      throw new IllegalStateException("""
              DEMO_USER e DEMO_PASSWORD são obrigatórios: esta aplicação não sobe sem \
              credencial definida. Defina as duas variáveis de ambiente com valores não \
              vazios (mínimo de 3 caracteres) antes de iniciar.""");
    }
    if (username.length() < MIN_LENGTH || password.length() < MIN_LENGTH) {
      throw new IllegalStateException(
              "DEMO_USER e DEMO_PASSWORD precisam ter ao menos " + MIN_LENGTH + " caracteres.");
    }
  }
}
