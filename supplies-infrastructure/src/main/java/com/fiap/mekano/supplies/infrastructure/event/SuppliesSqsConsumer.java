package com.fiap.mekano.supplies.infrastructure.event;

import java.util.HashMap;
import java.util.Map;
import com.fiap.mekano.supplies.infrastructure.observability.Rastreamento;
import com.fiap.mekano.supplies.domain.exception.AppException;
import com.fiap.mekano.supplies.domain.port.in.OsEvent;
import com.fiap.mekano.supplies.domain.port.in.OsEventHandlerPort;
import com.fiap.mekano.supplies.domain.port.in.ResultadoEvento;
import io.micrometer.core.instrument.MeterRegistry;
import io.quarkus.logging.Log;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.MessageSystemAttributeName;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

import java.util.Optional;

/**
 * Consumidor da fila {@code supplies-os-events.fifo} (nome proposto, RN-036, RN-049).
 *
 * <ul>
 *   <li>Mensagem invalida (JSON ilegivel, {@code eventId}/{@code osUuid} ausentes): vai DIRETO a DLQ,
 *       com log, sem novas entregas (RN-047, ERR-015).</li>
 *   <li>Sucesso ou duplicata: a mensagem e apagada da fila (idempotente por {@code eventId}).</li>
 *   <li>Falha de processamento: a mensagem fica na fila (visibility timeout) e a redrive policy a leva a
 *       DLQ; ao atingir {@code max-receive-count} conta falha definitiva (metrica e alerta, RN-048).</li>
 * </ul>
 */
@ApplicationScoped
public class SuppliesSqsConsumer {

    static final String METRICA_PROCESSADOS = "supplies.events.processados";
    static final String METRICA_INVALIDOS = "supplies.events.invalidos";
    static final String METRICA_FALHA_DEFINITIVA = "supplies.events.falha.definitiva";

    private final SqsClient sqsClient;
    private final OsEventParser parser;
    private final OsEventHandlerPort handler;
    private final MeterRegistry meterRegistry;
    private final String queueUrl;
    private final String dlqUrl;
    private final boolean consumerEnabled;
    private final int maxReceiveCount;

    public SuppliesSqsConsumer(SqsClient sqsClient,
                               OsEventParser parser,
                               OsEventHandlerPort handler,
                               MeterRegistry meterRegistry,
                               @ConfigProperty(name = "supplies.events.inbound-queue-url") Optional<String> queueUrl,
                               @ConfigProperty(name = "supplies.events.dlq-url") Optional<String> dlqUrl,
                               @ConfigProperty(name = "supplies.events.consumer-enabled", defaultValue = "false")
                               boolean consumerEnabled,
                               @ConfigProperty(name = "supplies.events.max-receive-count", defaultValue = "5")
                               int maxReceiveCount) {
        this.sqsClient = sqsClient;
        this.parser = parser;
        this.handler = handler;
        this.meterRegistry = meterRegistry;
        this.queueUrl = queueUrl.orElse("");
        this.dlqUrl = dlqUrl.orElse("");
        this.consumerEnabled = consumerEnabled;
        this.maxReceiveCount = maxReceiveCount;
    }

    @Scheduled(every = "${supplies.events.sqs-poll-interval:5s}",
            concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    public void poll() {
        if (!consumerEnabled || queueUrl.isBlank()) {
            return;
        }
        var resposta = sqsClient.receiveMessage(ReceiveMessageRequest.builder()
                .queueUrl(queueUrl)
                .maxNumberOfMessages(10)
                .waitTimeSeconds(1)
                .messageSystemAttributeNames(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT)
                .messageAttributeNames("All")
                .build());
        resposta.messages().forEach(mensagem -> Rastreamento.consumir("supplies-os-events",
                atributosDe(mensagem), mensagem.body(), mensagem.messageId(), () -> {
                    processarMensagem(mensagem);
                    return null;
                }));
    }

    private static Map<String, String> atributosDe(Message mensagem) {
        Map<String, String> atributos = new HashMap<>();
        mensagem.messageAttributes().forEach((nome, valor) -> {
            if (valor.stringValue() != null) {
                atributos.put(nome, valor.stringValue());
            }
        });
        return atributos;
    }

    /** Trata UMA mensagem; nunca propaga excecao (a mensagem de falha segue para reentrega). */
    void processarMensagem(Message mensagem) {
        OsEvent evento;
        try {
            evento = parser.parse(mensagem.body());
        } catch (EventoInvalidoException e) {
            enviarADlq(mensagem, e.getMessage());
            return;
        }

        try {
            ResultadoEvento resultado = handler.processar(evento);
            meterRegistry.counter(METRICA_PROCESSADOS, "eventType", evento.eventType(),
                    "resultado", resultado.name()).increment();
            apagar(mensagem);
        } catch (AppException e) {
            if (e.getStatus() == 400) {
                // Conteudo semanticamente invalido (ex.: item sem quantidade): reentregar nao adianta.
                enviarADlq(mensagem, e.getMessage());
                return;
            }
            registrarFalha(mensagem, evento, e);
        } catch (Exception e) {
            registrarFalha(mensagem, evento, e);
        }
    }

    private void registrarFalha(Message mensagem, OsEvent evento, Exception erro) {
        int recebimentos = recebimentos(mensagem);
        Log.warnf("Falha ao processar evento eventId=%s eventType=%s recebimento=%d/%d: %s",
                evento.eventId(), evento.eventType(), recebimentos, maxReceiveCount, erro.getMessage());
        if (recebimentos >= maxReceiveCount) {
            // Ultima entrega antes da DLQ da redrive policy: falha definitiva (RN-048).
            meterRegistry.counter(METRICA_FALHA_DEFINITIVA, "eventType", evento.eventType()).increment();
            Log.errorf("Falha definitiva de processamento: eventId=%s eventType=%s osUuid=%s",
                    evento.eventId(), evento.eventType(), evento.osUuid());
        }
    }

    private void enviarADlq(Message mensagem, String motivo) {
        meterRegistry.counter(METRICA_INVALIDOS).increment();
        Log.errorf("Mensagem invalida enviada direto a DLQ: messageId=%s, motivo=%s", mensagem.messageId(), motivo);
        if (dlqUrl.isBlank()) {
            Log.error("supplies.events.dlq-url nao configurada: mensagem invalida mantida na fila");
            return;
        }
        try {
            sqsClient.sendMessage(SendMessageRequest.builder()
                    .queueUrl(dlqUrl)
                    .messageBody(mensagem.body())
                    .messageGroupId("invalid")
                    .messageDeduplicationId(mensagem.messageId())
                    .build());
            apagar(mensagem);
        } catch (Exception e) {
            Log.errorf("Falha ao enviar mensagem invalida a DLQ: messageId=%s: %s", mensagem.messageId(),
                    e.getMessage());
        }
    }

    private void apagar(Message mensagem) {
        sqsClient.deleteMessage(DeleteMessageRequest.builder()
                .queueUrl(queueUrl)
                .receiptHandle(mensagem.receiptHandle())
                .build());
    }

    private static int recebimentos(Message mensagem) {
        String valor = mensagem.attributes() == null ? null
                : mensagem.attributes().get(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT);
        try {
            return valor == null ? 1 : Integer.parseInt(valor);
        } catch (NumberFormatException e) {
            return 1;
        }
    }
}
