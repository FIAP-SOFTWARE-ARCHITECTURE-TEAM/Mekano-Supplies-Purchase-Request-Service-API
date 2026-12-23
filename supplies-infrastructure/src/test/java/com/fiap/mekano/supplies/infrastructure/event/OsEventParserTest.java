package com.fiap.mekano.supplies.infrastructure.event;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fiap.mekano.supplies.domain.port.in.OsEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("OsEventParser")
class OsEventParserTest {

    private static final String EVENT_ID = "11111111-1111-1111-1111-111111111111";
    private static final String OS = "22222222-2222-2222-2222-222222222222";
    private static final String PECA = "33333333-3333-3333-3333-333333333333";

    private final ObjectMapper mapper = new ObjectMapper();
    private final OsEventParser parser = new OsEventParser(mapper);

    private static String corpo() {
        return """
                {"eventId":"%s","eventType":"ReservaPecasSolicitada","osUuid":"%s",
                 "occurredAt":"2026-12-01T10:00:00Z","orcamentoUuid":"44444444-4444-4444-4444-444444444444",
                 "tipo":"INICIAL","itens":[{"pecaUuid":"%s","quantidade":3}]}
                """.formatted(EVENT_ID, OS, PECA);
    }

    @Test
    @DisplayName("le o corpo cru com todos os campos")
    void corpoCru() {
        OsEvent e = parser.parse(corpo());

        assertThat(e.eventId()).isEqualTo(UUID.fromString(EVENT_ID));
        assertThat(e.eventType()).isEqualTo(OsEvent.RESERVA_PECAS_SOLICITADA);
        assertThat(e.osUuid()).isEqualTo(UUID.fromString(OS));
        assertThat(e.occurredAt()).isNotNull();
        assertThat(e.orcamentoUuid()).isNotNull();
        assertThat(e.tipo()).isEqualTo("INICIAL");
        assertThat(e.itens()).hasSize(1);
        assertThat(e.itens().get(0).quantidade()).isEqualTo(3L);
    }

    @Test
    @DisplayName("desembrulha o envelope do SNS (campo Message)")
    void envelopeSns() throws Exception {
        String envelope = mapper.writeValueAsString(java.util.Map.of("Type", "Notification", "Message", corpo()));

        assertThat(parser.parse(envelope).eventId()).isEqualTo(UUID.fromString(EVENT_ID));
    }

    @Test
    @DisplayName("le OsTransitioned com statusAnterior e statusNovo, sem itens")
    void transicao() {
        OsEvent e = parser.parse("""
                {"eventId":"%s","eventType":"OsTransitioned","osUuid":"%s","occurredAt":"nao-e-data",
                 "statusAnterior":"FINALIZADA","statusNovo":"EM_EXECUCAO"}
                """.formatted(EVENT_ID, OS));

        assertThat(e.statusAnterior()).isEqualTo("FINALIZADA");
        assertThat(e.statusNovo()).isEqualTo("EM_EXECUCAO");
        assertThat(e.itens()).isEmpty();
        assertThat(e.occurredAt()).isNull();
        assertThat(e.orcamentoUuid()).isNull();
    }

    @Test
    @DisplayName("rejeita corpo vazio, JSON ilegivel e valor que nao e objeto")
    void corposInvalidos() {
        assertThatThrownBy(() -> parser.parse(null)).isInstanceOf(EventoInvalidoException.class);
        assertThatThrownBy(() -> parser.parse("  ")).isInstanceOf(EventoInvalidoException.class);
        assertThatThrownBy(() -> parser.parse("{nao e json")).isInstanceOf(EventoInvalidoException.class);
        assertThatThrownBy(() -> parser.parse("[1,2]")).isInstanceOf(EventoInvalidoException.class);
        assertThatThrownBy(() -> parser.parse("{\"Message\":\"{quebrado\"}"))
                .isInstanceOf(EventoInvalidoException.class);
    }

    @Test
    @DisplayName("rejeita eventId, osUuid ou eventType ausentes ou invalidos")
    void camposObrigatorios() {
        assertThatThrownBy(() -> parser.parse("{\"eventType\":\"X\",\"osUuid\":\"%s\"}".formatted(OS)))
                .isInstanceOf(EventoInvalidoException.class).hasMessageContaining("eventId");
        assertThatThrownBy(() -> parser.parse("{\"eventId\":\"%s\",\"eventType\":\"X\"}".formatted(EVENT_ID)))
                .isInstanceOf(EventoInvalidoException.class).hasMessageContaining("osUuid");
        assertThatThrownBy(() -> parser.parse("{\"eventId\":\"%s\",\"osUuid\":\"%s\"}".formatted(EVENT_ID, OS)))
                .isInstanceOf(EventoInvalidoException.class).hasMessageContaining("eventType");
        assertThatThrownBy(() -> parser.parse(
                "{\"eventId\":\"abc\",\"eventType\":\"X\",\"osUuid\":\"%s\"}".formatted(OS)))
                .isInstanceOf(EventoInvalidoException.class).hasMessageContaining("UUID invalido");
    }

    @Test
    @DisplayName("rejeita item sem pecaUuid ou sem quantidade numerica")
    void itensInvalidos() {
        String base = "{\"eventId\":\"%s\",\"eventType\":\"ReservaPecasSolicitada\",\"osUuid\":\"%s\",\"itens\":%s}";
        assertThatThrownBy(() -> parser.parse(base.formatted(EVENT_ID, OS, "[{\"quantidade\":1}]")))
                .isInstanceOf(EventoInvalidoException.class);
        assertThatThrownBy(() -> parser.parse(base.formatted(EVENT_ID, OS, "[{\"pecaUuid\":\"%s\"}]".formatted(PECA))))
                .isInstanceOf(EventoInvalidoException.class);
        assertThat(parser.parse(base.formatted(EVENT_ID, OS, "\"x\"")).itens()).isEmpty();
    }
}
