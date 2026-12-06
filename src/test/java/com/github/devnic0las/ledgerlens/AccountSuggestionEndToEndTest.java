package com.github.devnic0las.ledgerlens;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Sugestão de conta ponta a ponta: servidor real, Postgres real, sugeridor falso real. Prova o
 * que o teste de controller não pode provar — que a sugestão aponta para uma conta que existe
 * no banco e que <b>nada</b> é gravado ao sugerir.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class AccountSuggestionEndToEndTest {

  /**
   * Credencial do usuário de teste (perfil `test`: demo/demo).
   *
   * <p>Vai como header {@code Authorization} em cada requisição, via {@code request(String)},
   * e não por {@code Authenticator}: o {@code Authenticator} do JDK só reage depois de um 401
   * <b>com {@code WWW-Authenticate}</b>, e o backend deixou de enviar esse header de propósito
   * (ele quebra clientes JavaScript no navegador). Sem challenge, o {@code Authenticator} nunca
   * autenticaria e todos os testes receberiam 401.
   */
  private static final String TEST_USER = "demo";
  private static final String TEST_PASSWORD = "demo";

  private final HttpClient http = HttpClient.newHttpClient();

  @LocalServerPort
  int port;

  @Autowired
  JdbcClient jdbc;

  /**
   * O corte de candidatas vale na borda real: com mais contas que o limite, a que casa com a
   * descrição ainda é sugerida. Isso prova que o filtro não corta às cegas pela ordem do banco,
   * que era exatamente o risco ao reduzir o prompt.
   */
  @Test
  void suggestsTheMatchingAccountEvenWhenThereAreMoreAccountsThanTheLimit() throws Exception {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();
    // 40 contas que não casam, inseridas antes, para que a casada fique no fim da ordem do banco.
    for (int i = 1; i <= 40; i++) {
      anAccount("Conta " + String.format("%02d", i), "EXPENSE");
    }
    var market = anAccount("Mercado Alimentacao", "EXPENSE");

    var suggestion = suggest("Compra no mercado");

    assertTrue(suggestion.body().contains(market.toString()),
            "a conta que casa tem que entrar nas candidatas mesmo estando depois do corte: "
                    + suggestion.body());
  }

  @Test
  void suggestsAnExistingAccountByDescriptionWithoutWritingAnything() throws Exception {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();
    var market = anAccount("Mercado", "EXPENSE");
    var before = counts();

    var response = suggest("Compra no mercado");

    assertEquals(200, response.statusCode(), response.body());
    assertTrue(response.body().contains("\"accountId\":\"" + market + "\""), response.body());
    assertTrue(response.body().contains("\"confidence\":1.0"), response.body());
    assertEquals(before, counts(), "sugerir não pode gravar nada");
  }

  /** Nenhuma conta cadastrada: 200 com sugestão vazia, não 404 e não 500. */
  @Test
  void noAccountsAtAllIsAnEmptySuggestion() throws Exception {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();

    var response = suggest("Compra no mercado");

    assertEquals(200, response.statusCode(), response.body());
    assertTrue(response.body().contains("\"confidence\":0.0"), response.body());
    assertFalse(response.body().contains("\"accountId\""), response.body());
  }

  @Test
  void descriptionWithoutAnyMatchIsAnEmptySuggestion() throws Exception {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();
    anAccount("Mercado", "EXPENSE");

    var response = suggest("Combustível do carro");

    assertEquals(200, response.statusCode(), response.body());
    assertFalse(response.body().contains("\"accountId\""), response.body());
  }

  @Test
  void blankDescriptionIs400() throws Exception {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();

    assertEquals(400, suggest("   ").statusCode());
  }

  @Test
  void descriptionLongerThan200CharactersIs400() throws Exception {
    jdbc.sql("TRUNCATE TABLE entry, transaction, account").update();

    var response = suggest("a".repeat(201));

    assertEquals(400, response.statusCode(), response.body());
  }

  private HttpResponse<String> suggest(String description) throws Exception {
    return http.send(request("/transactions/suggest-account")
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(
                    "{\"description\":\"" + description + "\"}"))
            .build(), HttpResponse.BodyHandlers.ofString());
  }

  private String counts() {
    return jdbc.sql("SELECT (SELECT count(*) FROM account) || '/' || (SELECT count(*) FROM transaction) "
                    + "|| '/' || (SELECT count(*) FROM entry)")
            .query(String.class)
            .single();
  }

  /** Builder de requisição já autenticado com o Basic do usuário de teste. */
  private HttpRequest.Builder request(String path) {
    return HttpRequest.newBuilder(uri(path))
            .header("Authorization", basic());
  }

  private static String basic() {
    return "Basic " + java.util.Base64.getEncoder()
            .encodeToString((TEST_USER + ":" + TEST_PASSWORD).getBytes(java.nio.charset.StandardCharsets.UTF_8));
  }

  private URI uri(String path) {
    return URI.create("http://localhost:" + port + path);
  }

  private UUID anAccount(String name, String type) {
    var id = UUID.randomUUID();
    jdbc.sql("INSERT INTO account (id, name, type, currency) VALUES (:id, :name, :type, 'BRL')")
            .param("id", id)
            .param("name", name)
            .param("type", type)
            .update();
    return id;
  }
}
