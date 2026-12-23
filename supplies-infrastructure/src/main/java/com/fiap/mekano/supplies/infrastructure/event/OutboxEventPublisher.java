package com.fiap.mekano.supplies.infrastructure.event;

import com.fiap.mekano.supplies.infrastructure.observability.Rastreamento;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fiap.mekano.supplies.domain.port.out.EventPublisherPort;
import com.fiap.mekano.supplies.domain.port.out.ReservaRecusadaEvent;
import com.fiap.mekano.supplies.infrastructure.entity.OutboxEventEntity;
import jakarta.enterprise.context.ApplicationScoped;

import java.time.temporal.ChronoUnit;

/**
 * Outbox transacional: grava o evento em {@code outbox_events} na mesma transacao do caso de uso; o
 * envio a os-inbound.fifo fica a cargo do {@link OutboxRelayJob} (RN-049).
 */
@ApplicationScoped
public class OutboxEventPublisher implements EventPublisherPort {

    static final String VERSION = "1.0";

    private final OutboxEventPanacheRepository repository;
    private final ObjectMapper objectMapper;

    public OutboxEventPublisher(OutboxEventPanacheRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    @Override
    public void publicarReservaRecusada(ReservaRecusadaEvent evento) {
        OutboxEventEntity entity = new OutboxEventEntity();
        entity.setEventId(evento.eventId());
        entity.setAggregateId(evento.osUuid());
        entity.setEventType(ReservaRecusadaEvent.EVENT_TYPE);
        entity.setPayload(serializar(evento));
        entity.setStatus(OutboxEventEntity.PENDING);
        entity.setTraceParent(Rastreamento.traceparentAtual());
        entity.setCorrelationId(Rastreamento.correlacaoAtual());
        repository.persist(entity);
    }

    String serializar(ReservaRecusadaEvent evento) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("eventId", evento.eventId().toString());
        node.put("eventType", ReservaRecusadaEvent.EVENT_TYPE);
        node.put("version", VERSION);
        node.put("osUuid", evento.osUuid().toString());
        node.put("occurredAt", evento.occurredAt().truncatedTo(ChronoUnit.SECONDS).toString());
        if (evento.orcamentoUuid() != null) {
            node.put("orcamentoUuid", evento.orcamentoUuid().toString());
        }
        node.put("tipo", evento.tipo());
        ArrayNode itens = node.putArray("itens");
        evento.itens().forEach(item -> itens.addObject()
                .put("pecaUuid", item.pecaUuid().toString())
                .put("motivo", item.motivo()));
        try {
            return objectMapper.writeValueAsString(node);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Erro ao serializar o evento " + ReservaRecusadaEvent.EVENT_TYPE, e);
        }
    }
}
