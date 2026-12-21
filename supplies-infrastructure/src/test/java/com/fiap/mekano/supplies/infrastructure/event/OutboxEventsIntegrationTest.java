package com.fiap.mekano.supplies.infrastructure.event;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fiap.mekano.supplies.domain.port.out.ReservaRecusadaEvent;
import com.fiap.mekano.supplies.infrastructure.entity.OutboxEventEntity;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.quarkus.test.TestTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@QuarkusTest
@DisplayName("Outbox e processed_events")
class OutboxEventsIntegrationTest {

    @Inject
    OutboxEventPublisher publisher;

    @Inject
    OutboxEventPanacheRepository outboxRepository;

    @Inject
    ProcessedEventsAdapter processedEvents;

    @Inject
    ObjectMapper objectMapper;

    @Test
    @TestTransaction
    @DisplayName("RN-043: ReservaPecasRecusada e gravada PENDING no outbox com o payload do contrato")
    void publicaNoOutbox() throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID os = UUID.randomUUID();
        UUID peca = UUID.randomUUID();

        publisher.publicarReservaRecusada(new ReservaRecusadaEvent(eventId, os,
                Instant.parse("2026-12-01T10:00:00.123Z"), UUID.randomUUID(), "INICIAL",
                List.of(new ReservaRecusadaEvent.ItemRecusado(peca, ReservaRecusadaEvent.MOTIVO_PECA_INATIVA))));

        OutboxEventEntity gravado = outboxRepository.find("eventId", eventId).firstResult();
        assertThat(gravado.getStatus()).isEqualTo(OutboxEventEntity.PENDING);
        assertThat(gravado.getAggregateId()).isEqualTo(os);
        assertThat(gravado.getEventType()).isEqualTo("ReservaPecasRecusada");
        assertThat(gravado.getAttempts()).isZero();
        JsonNode payload = objectMapper.readTree(gravado.getPayload());
        assertThat(payload.get("eventId").asText()).isEqualTo(eventId.toString());
        assertThat(payload.get("osUuid").asText()).isEqualTo(os.toString());
        assertThat(payload.get("version").asText()).isEqualTo("1.0");
        assertThat(payload.get("occurredAt").asText()).isEqualTo("2026-12-01T10:00:00Z");
        assertThat(payload.get("itens").get(0).get("motivo").asText()).isEqualTo("PECA_INATIVA");
    }

    @Test
    @TestTransaction
    @DisplayName("RN-047: processed_events registra e reconhece o eventId")
    void processedEvents() {
        UUID id = UUID.randomUUID();

        assertThat(processedEvents.jaProcessado(id)).isFalse();
        processedEvents.registrar(id, "OSFinalizada");

        assertThat(processedEvents.jaProcessado(id)).isTrue();
    }

    @Test
    @TestTransaction
    @DisplayName("relay publica com group=osUuid e dedup=eventId e marca PUBLISHED")
    void relayPublica() {
        SqsClient sqs = mock(SqsClient.class);
        OutboxRelayJob relay = relay(sqs, true);
        OutboxEventEntity evento = pendente();

        relay.publicar(evento);

        org.mockito.ArgumentCaptor<SendMessageRequest> captor =
                org.mockito.ArgumentCaptor.forClass(SendMessageRequest.class);
        verify(sqs).sendMessage(captor.capture());
        assertThat(captor.getValue().messageGroupId()).isEqualTo(evento.getAggregateId().toString());
        assertThat(captor.getValue().messageDeduplicationId()).isEqualTo(evento.getEventId().toString());
        assertThat(evento.getStatus()).isEqualTo(OutboxEventEntity.PUBLISHED);
        assertThat(evento.getPublishedAt()).isNotNull();
    }

    @Test
    @TestTransaction
    @DisplayName("falha no SQS conta tentativa e mantem PENDING; na 10a tentativa vira FAILED")
    void relayFalha() {
        SqsClient sqs = mock(SqsClient.class);
        when(sqs.sendMessage(any(SendMessageRequest.class))).thenThrow(new RuntimeException("sqs fora"));
        OutboxRelayJob relay = relay(sqs, true);
        OutboxEventEntity evento = pendente();

        relay.publicar(evento);
        assertThat(evento.getStatus()).isEqualTo(OutboxEventEntity.PENDING);
        assertThat(evento.getAttempts()).isEqualTo(1);
        assertThat(evento.getLastError()).contains("sqs fora");

        evento.setAttempts(OutboxRelayJob.MAX_ATTEMPTS - 1);
        relay.publicar(evento);
        assertThat(evento.getStatus()).isEqualTo(OutboxEventEntity.FAILED);
    }

    @Test
    @TestTransaction
    @DisplayName("processPending le PENDING do banco e publica; desligado nao toca no SQS")
    void relayProcessaPendentes() {
        SqsClient sqs = mock(SqsClient.class);
        OutboxEventEntity evento = pendente();
        outboxRepository.persist(evento);

        relay(sqs, false).processPending();
        verify(sqs, never()).sendMessage(any(SendMessageRequest.class));

        relay(sqs, true).processPending();
        verify(sqs).sendMessage(any(SendMessageRequest.class));
        assertThat(evento.getStatus()).isEqualTo(OutboxEventEntity.PUBLISHED);
    }

    private OutboxRelayJob relay(SqsClient sqs, boolean habilitado) {
        return new OutboxRelayJob(outboxRepository, sqs, new SimpleMeterRegistry(),
                Optional.of("http://sqs/os-inbound.fifo"), habilitado);
    }

    private static OutboxEventEntity pendente() {
        OutboxEventEntity e = new OutboxEventEntity();
        e.setEventId(UUID.randomUUID());
        e.setAggregateId(UUID.randomUUID());
        e.setEventType("ReservaPecasRecusada");
        e.setPayload("{}");
        e.setStatus(OutboxEventEntity.PENDING);
        return e;
    }
}
