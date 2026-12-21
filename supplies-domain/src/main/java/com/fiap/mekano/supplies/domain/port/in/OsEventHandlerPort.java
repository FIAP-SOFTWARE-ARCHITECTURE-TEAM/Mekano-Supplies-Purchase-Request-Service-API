package com.fiap.mekano.supplies.domain.port.in;

/** Porta de entrada dos eventos da OS (fila supplies-os-events.fifo). */
public interface OsEventHandlerPort {

    /**
     * Aplica o evento em UMA transacao (tudo ou nada, RN-010) junto com o registro em
     * processed_events. Falhas transitorias propagam excecao para a mensagem ser reentregue.
     */
    ResultadoEvento processar(OsEvent evento);
}
