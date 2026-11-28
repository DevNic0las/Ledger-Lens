package com.github.devnic0las.ledgerlens.ledger.api;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.UUID;

/**
 * Resposta de {@code POST /transactions/suggest-account}.
 *
 * <p>{@code accountId} é omitido do JSON quando nulo (sugestão vazia ou confiança baixa).
 * {@code confidence} aparece <b>sempre</b>, inclusive no caso vazio: é ele que diferencia
 * "não reconheci nada" ({@code 0.0}) de "reconheci de longe" (por exemplo {@code 0.4}), e
 * omitir o campo obrigaria o cliente a distinguir os dois casos por ausência de chave.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
record SuggestionResponse(UUID accountId, double confidence) {
}
