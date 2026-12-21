package com.fiap.mekano.supplies.infrastructure.event;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fiap.mekano.supplies.domain.exception.AppException;
import com.fiap.mekano.supplies.domain.port.in.OsEvent;
import com.fiap.mekano.supplies.domain.port.in.OsEventHandlerPort;
import com.fiap.mekano.supplies.domain.port.in.ResultadoEvento;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.MessageSystemAttributeName;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageResponse;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("SuppliesSqsConsumer")
class SuppliesSqsConsumerTest {

    private static final String FILA = "http://sqs/supplies-os-events.fifo";
    private static final String DLQ = "http://sqs/supplies-os-events-dlq.fifo";
    private static final String CORPO = """
            {"eventId":"11111111-1111-1111-1111-111111111111","eventType":"OSFinalizada",
             "osUuid":"22222222-2222-2222-2222-222222222222"}""";

    private SqsClient sqs;
    private OsEventHandlerPort handler;
    private SimpleMeterRegistry metricas;

    @BeforeEach
    void setUp() {
        sqs = mock(SqsClient.class);
        handler = mock(OsEventHandlerPort.class);
        metricas = new SimpleMeterRegistry();
    }

    private SuppliesSqsConsumer consumidor(boolean habilitado, String fila, String dlq) {
        return new SuppliesSqsConsumer(sqs, new OsEventParser(new ObjectMapper()), handler, metricas,
                Optional.ofNullable(fila), Optional.ofNullable(dlq), habilitado, 5);
    }

    private static Message msg(String corpo, String recebimentos) {
        Message.Builder b = Message.builder().messageId("m-1").receiptHandle("rh-1").body(corpo);
        if (recebimentos != null) {
            b.attributes(Map.of(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT, recebimentos));
        }
        return b.build();
    }

    @Test
    @DisplayName("sucesso: processa e apaga a mensagem da fila")
    void sucessoApaga() {
        when(handler.processar(any())).thenReturn(ResultadoEvento.PROCESSADO);

        consumidor(true, FILA, DLQ).processarMensagem(msg(CORPO, "1"));

        verify(sqs).deleteMessage(DeleteMessageRequest.builder().queueUrl(FILA).receiptHandle("rh-1").build());
        assertThat(metricas.find(SuppliesSqsConsumer.METRICA_PROCESSADOS).counter().count()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("duplicata (DUPLICADO) tambem e apagada, sem reprocessar")
    void duplicataApaga() {
        when(handler.processar(any())).thenReturn(ResultadoEvento.DUPLICADO);

        consumidor(true, FILA, DLQ).processarMensagem(msg(CORPO, "1"));

        verify(sqs).deleteMessage(any(DeleteMessageRequest.class));
    }

    @Test
    @DisplayName("RN-047: mensagem invalida vai direto a DLQ e e apagada, sem chamar o handler")
    void invalidaVaiParaDlq() {
        consumidor(true, FILA, DLQ).processarMensagem(msg("{lixo", "1"));

        verifyNoInteractions(handler);
        verify(sqs).sendMessage(any(SendMessageRequest.class));
        verify(sqs).deleteMessage(any(DeleteMessageRequest.class));
        assertThat(metricas.find(SuppliesSqsConsumer.METRICA_INVALIDOS).counter().count()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("evento com conteudo invalido (AppException 400) tambem vai direto a DLQ")
    void conteudoInvalidoVaiParaDlq() {
        when(handler.processar(any())).thenThrow(new AppException(400, "item invalido"));

        consumidor(true, FILA, DLQ).processarMensagem(msg(CORPO, "1"));

        verify(sqs).sendMessage(any(SendMessageRequest.class));
        verify(sqs).deleteMessage(any(DeleteMessageRequest.class));
    }

    @Test
    @DisplayName("sem DLQ configurada a mensagem invalida e mantida na fila")
    void semDlqMantemMensagem() {
        consumidor(true, FILA, null).processarMensagem(msg("{lixo", "1"));

        verify(sqs, never()).sendMessage(any(SendMessageRequest.class));
        verify(sqs, never()).deleteMessage(any(DeleteMessageRequest.class));
    }

    @Test
    @DisplayName("falha ao enviar a DLQ nao apaga a mensagem original")
    void falhaNaDlq() {
        when(sqs.sendMessage(any(SendMessageRequest.class))).thenThrow(new RuntimeException("sqs fora"));

        consumidor(true, FILA, DLQ).processarMensagem(msg("{lixo", "1"));

        verify(sqs, never()).deleteMessage(any(DeleteMessageRequest.class));
    }

    @Test
    @DisplayName("falha de processamento deixa a mensagem na fila (nao apaga, nao envia a DLQ) e nao conta falha definitiva")
    void falhaMantemMensagem() {
        when(handler.processar(any())).thenThrow(new AppException(503, "registry fora"));

        consumidor(true, FILA, DLQ).processarMensagem(msg(CORPO, "2"));

        verify(sqs, never()).deleteMessage(any(DeleteMessageRequest.class));
        verify(sqs, never()).sendMessage(any(SendMessageRequest.class));
        assertThat(metricas.find(SuppliesSqsConsumer.METRICA_FALHA_DEFINITIVA).counter()).isNull();
    }

    @Test
    @DisplayName("RN-048: na ultima entrega (max-receive-count) a falha vira metrica de falha definitiva")
    void falhaDefinitiva() {
        when(handler.processar(any())).thenThrow(new IllegalStateException("erro inesperado"));

        consumidor(true, FILA, DLQ).processarMensagem(msg(CORPO, "5"));

        assertThat(metricas.find(SuppliesSqsConsumer.METRICA_FALHA_DEFINITIVA).counter().count()).isEqualTo(1.0);
        verify(sqs, never()).deleteMessage(any(DeleteMessageRequest.class));
    }

    @Test
    @DisplayName("contador de recebimentos ausente ou ilegivel conta como 1")
    void recebimentosIlegiveis() {
        when(handler.processar(any())).thenThrow(new IllegalStateException("x"));

        consumidor(true, FILA, DLQ).processarMensagem(msg(CORPO, null));
        consumidor(true, FILA, DLQ).processarMensagem(msg(CORPO, "abc"));

        assertThat(metricas.find(SuppliesSqsConsumer.METRICA_FALHA_DEFINITIVA).counter()).isNull();
    }

    @Test
    @DisplayName("poll desligado ou sem fila nao consulta o SQS")
    void pollDesligado() {
        consumidor(false, FILA, DLQ).poll();
        consumidor(true, "", DLQ).poll();
        consumidor(true, null, DLQ).poll();

        verifyNoInteractions(sqs);
    }

    @Test
    @DisplayName("poll habilitado le a fila e processa cada mensagem")
    void pollProcessa() {
        when(sqs.receiveMessage(any(ReceiveMessageRequest.class)))
                .thenReturn(ReceiveMessageResponse.builder().messages(msg(CORPO, "1"), msg(CORPO, "1")).build());
        when(handler.processar(any())).thenReturn(ResultadoEvento.PROCESSADO);

        consumidor(true, FILA, DLQ).poll();

        verify(handler, org.mockito.Mockito.times(2)).processar(any(OsEvent.class));
        verify(sqs, org.mockito.Mockito.times(2)).deleteMessage(any(DeleteMessageRequest.class));
    }
}
