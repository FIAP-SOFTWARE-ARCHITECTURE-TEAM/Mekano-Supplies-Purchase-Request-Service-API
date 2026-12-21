package com.fiap.mekano.supplies.infrastructure.event;

import com.fiap.mekano.supplies.domain.port.in.OsEvent;
import com.fiap.mekano.supplies.domain.port.in.OsEventHandlerPort;
import com.fiap.mekano.supplies.domain.port.in.ResultadoEvento;
import jakarta.enterprise.context.ApplicationScoped;

/** Handler de teste: o modulo de infraestrutura nao enxerga a camada de aplicacao. */
@ApplicationScoped
public class OsEventHandlerStub implements OsEventHandlerPort {

    @Override
    public ResultadoEvento processar(OsEvent evento) {
        return ResultadoEvento.PROCESSADO;
    }
}
