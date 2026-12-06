package com.github.devnic0las.ledgerlens.ledger.api;

import com.github.devnic0las.ledgerlens.ledger.domain.ListingCursor;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.UUID;

/**
 * Traduz o {@link ListingCursor} para um token opaco de URL e de volta.
 *
 * <p><b>Por que opaco.</b> A ordenação do extrato é detalhe interno: hoje é
 * {@code (occurred_at, id)}, amanhã pode ganhar uma coluna. Se o cursor fosse
 * {@code ?after=2026-01-01T10:00:00Z&id=...}, mudar a ordenação quebraria todo cliente que
 * aprendesse a montá-lo. Com um token que o cliente só devolve, a mudança fica do lado de cá.
 *
 * <p><b>Base64 de URL, não de MIME.</b> O token vai em query string: {@code +} e {@code /} do
 * base64 comum teriam que ser escapados, e um cliente que esqueça o escape manda outro valor.
 *
 * <p><b>Cursor inválido é {@code 400}, não {@code 500}.</b> O token vem do cliente; lixo nele é
 * pedido malformado. {@link InvalidCursorException} existe para a borda distinguir "o cliente
 * mandou algo que não é cursor" de "nós quebramos".
 */
final class CursorCodec {

  private static final String SEPARATOR = "|";

  private CursorCodec() {
  }

  static String encode(ListingCursor cursor) {
    if (cursor == null || cursor.isFirst()) {
      return null;
    }
    var raw = cursor.occurredAt() + SEPARATOR + cursor.id();
    return Base64.getUrlEncoder().withoutPadding()
            .encodeToString(raw.getBytes(StandardCharsets.UTF_8));
  }

  /**
   * @param token token vindo da query string; {@code null} ou em branco significa "do início"
   * @throws InvalidCursorException se o token não decodifica ou não tem a forma esperada
   */
  static ListingCursor decode(String token) {
    if (token == null || token.isBlank()) {
      return ListingCursor.first();
    }
    try {
      var raw = new String(Base64.getUrlDecoder().decode(token), StandardCharsets.UTF_8);
      var parts = raw.split("\\|", -1);
      if (parts.length != 2) {
        throw new InvalidCursorException("Cursor has an unexpected shape");
      }
      var occurredAt = Instant.parse(parts[0]);
      var id = UUID.fromString(parts[1]);
      return new ListingCursor(occurredAt, id);
    } catch (IllegalArgumentException | DateTimeParseException exception) {
      // IllegalArgumentException cobre base64 inválido e UUID malformado; DateTimeParseException
      // é subclasse de RuntimeException mas não de IllegalArgumentException — os dois são
      // "token torto", e nenhum dos dois é bug nosso.
      throw new InvalidCursorException("Cursor is not a valid pagination token");
    }
  }

  /** Pedido com cursor ilegível: erro do cliente, traduzido para {@code 400} na borda. */
  static final class InvalidCursorException extends RuntimeException {
    InvalidCursorException(String message) {
      super(message);
    }
  }
}
