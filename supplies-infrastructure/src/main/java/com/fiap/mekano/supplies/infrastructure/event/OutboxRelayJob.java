package com.fiap.mekano.supplies.infrastructure.event;

import java.util.HashMap;
import com.fiap.mekano.supplies.infrastructure.observability.Rastreamento;
import com.fiap.mekano.supplies.infrastructure.entity.OutboxEventEntity;
import io.micrometer.core.instrument.MeterRegistry;
import io.quarkus.logging.Log;
import io.quarkus.panache.common.Page;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.MessageAttributeValue;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Relay do outbox: envia os eventos PENDING a {@code os-inbound.fifo} (envio direto a fila, API_CONTRACTS
 * §6.1) com {@code MessageGroupId = osUuid} e {@code MessageDeduplicationId = eventId}.
 */
@ApplicationScoped
public class OutboxRelayJob {

    static final int MAX_ATTEMPTS = 10;
    static final int BATCH_SIZE = 20;

    private final OutboxEventPanacheRepository repository;
    private final SqsClient sqsClient;
    private final MeterRegistry meterRegistry;
    private final String queueUrl;
    private final boolean relayEnabled;

    public OutboxRelayJob(OutboxEventPanacheRepository repository,
                          SqsClient sqsClient,
                          MeterRegistry meterRegistry,
                          @ConfigProperty(name = "supplies.events.os-inbound-queue-url") Optional<String> queueUrl,
                          @ConfigProperty(name = "supplies.events.relay-enabled", defaultValue = "false")
                          boolean relayEnabled) {
        this.repository = repository;
        this.sqsClient = sqsClient;
        this.meterRegistry = meterRegistry;
        this.queueUrl = queueUrl.orElse("");
        this.relayEnabled = relayEnabled;
    }

    @Scheduled(every = "${supplies.events.outbox-interval:5s}",
            concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    @Transactional
    public void processPending() {
        if (!relayEnabled || queueUrl.isBlank()) {
            return;
        }
        List<OutboxEventEntity> pendentes = repository
                .find("status = ?1 order by createdAt asc, id asc", OutboxEventEntity.PENDING)
                .page(Page.of(0, BATCH_SIZE))
                .list();
        pendentes.forEach(this::publicar);
    }

    private static MessageAttributeValue texto(String valor) {
        return MessageAttributeValue.builder().dataType("String").stringValue(valor).build();
    }

    void publicar(OutboxEventEntity evento) {
        try {
            Rastreamento.publicar("os-inbound", evento.getTraceParent(), evento.getCorrelationId(), rastreio -> {
                Map<String, MessageAttributeValue> atributos = new HashMap<>();
                atributos.put("eventType", texto(evento.getEventType()));
                rastreio.forEach((nome, valor) -> atributos.put(nome, texto(valor)));
                sqsClient.sendMessage(SendMessageRequest.builder()
                        .queueUrl(queueUrl)
                        .messageBody(evento.getPayload())
                        .messageGroupId(evento.getAggregateId().toString())
                        .messageDeduplicationId(evento.getEventId().toString())
                        .messageAttributes(atributos)
                        .build());
            });
            evento.setStatus(OutboxEventEntity.PUBLISHED);
            evento.setPublishedAt(LocalDateTime.now());
            evento.setLastError(null);
            meterRegistry.counter("supplies.outbox.publicados", "eventType", evento.getEventType()).increment();
        } catch (Exception e) {
            int tentativas = evento.getAttempts() + 1;
            evento.setAttempts(tentativas);
            evento.setLastError(e.getMessage());
            if (tentativas >= MAX_ATTEMPTS) {
                evento.setStatus(OutboxEventEntity.FAILED);
                meterRegistry.counter("supplies.outbox.falhas.definitivas", "eventType", evento.getEventType())
                        .increment();
            }
            Log.warnf("Falha ao publicar outbox eventId=%s eventType=%s tentativa=%d: %s",
                    evento.getEventId(), evento.getEventType(), tentativas, e.getMessage());
        }
    }
}
