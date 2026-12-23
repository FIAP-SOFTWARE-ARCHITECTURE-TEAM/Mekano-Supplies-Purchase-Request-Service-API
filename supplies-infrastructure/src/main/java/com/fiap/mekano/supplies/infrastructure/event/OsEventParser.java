package com.fiap.mekano.supplies.infrastructure.event;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fiap.mekano.supplies.domain.port.in.ItemPedidoPeca;
import com.fiap.mekano.supplies.domain.port.in.OsEvent;
import jakarta.enterprise.context.ApplicationScoped;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Converte o corpo da mensagem SQS no {@link OsEvent}. Aceita o envelope do SNS (campo {@code Message})
 * e o corpo cru. Exige {@code eventId}, {@code eventType} e {@code osUuid} (RN-047).
 */
@ApplicationScoped
public class OsEventParser {

    private final ObjectMapper objectMapper;

    public OsEventParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public OsEvent parse(String corpo) {
        if (corpo == null || corpo.isBlank()) {
            throw new EventoInvalidoException("Corpo vazio");
        }
        JsonNode raiz = lerJson(corpo);
        if (raiz.hasNonNull("Message") && raiz.get("Message").isTextual()) {
            raiz = lerJson(raiz.get("Message").asText());
        }
        if (!raiz.isObject()) {
            throw new EventoInvalidoException("Evento nao e um objeto JSON");
        }

        UUID eventId = uuid(raiz, "eventId", true);
        UUID osUuid = uuid(raiz, "osUuid", true);
        String eventType = texto(raiz, "eventType");
        if (eventType == null) {
            throw new EventoInvalidoException("Campo obrigatorio ausente: eventType");
        }

        return new OsEvent(
                eventId,
                eventType,
                osUuid,
                instante(raiz.path("occurredAt")),
                uuid(raiz, "orcamentoUuid", false),
                texto(raiz, "tipo"),
                itens(raiz.path("itens")),
                texto(raiz, "statusAnterior"),
                texto(raiz, "statusNovo"));
    }

    private JsonNode lerJson(String texto) {
        try {
            return objectMapper.readTree(texto);
        } catch (Exception e) {
            throw new EventoInvalidoException("JSON ilegivel", e);
        }
    }

    private static List<ItemPedidoPeca> itens(JsonNode node) {
        List<ItemPedidoPeca> itens = new ArrayList<>();
        if (!node.isArray()) {
            return itens;
        }
        for (JsonNode item : node) {
            UUID pecaUuid = uuid(item, "pecaUuid", true);
            JsonNode quantidade = item.path("quantidade");
            if (!quantidade.canConvertToLong()) {
                throw new EventoInvalidoException("Item sem quantidade valida");
            }
            itens.add(new ItemPedidoPeca(pecaUuid, quantidade.asLong()));
        }
        return itens;
    }

    private static UUID uuid(JsonNode node, String campo, boolean obrigatorio) {
        String valor = texto(node, campo);
        if (valor == null) {
            if (obrigatorio) {
                throw new EventoInvalidoException("Campo obrigatorio ausente: " + campo);
            }
            return null;
        }
        try {
            return UUID.fromString(valor);
        } catch (IllegalArgumentException e) {
            throw new EventoInvalidoException("UUID invalido em " + campo, e);
        }
    }

    private static String texto(JsonNode node, String campo) {
        JsonNode valor = node.path(campo);
        if (valor.isMissingNode() || valor.isNull() || valor.asText().isBlank()) {
            return null;
        }
        return valor.asText();
    }

    private static Instant instante(JsonNode node) {
        if (node.isMissingNode() || node.isNull() || node.asText().isBlank()) {
            return null;
        }
        try {
            return Instant.parse(node.asText());
        } catch (Exception e) {
            return null;
        }
    }
}
