package com.fiap.mekano.supplies.infrastructure.event;

/** Mensagem ilegivel ou incompleta: vai direto a DLQ, sem novas entregas (RN-047, ERR-015). */
public class EventoInvalidoException extends RuntimeException {

    public EventoInvalidoException(String message) {
        super(message);
    }

    public EventoInvalidoException(String message, Throwable cause) {
        super(message, cause);
    }
}
