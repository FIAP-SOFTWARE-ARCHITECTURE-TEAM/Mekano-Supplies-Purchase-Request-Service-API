package com.fiap.mekano.supplies.rest.api.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
public class DefinirMinimoRequest {

    /** ERR-012: nao pode ser negativo (a validacao de faixa fica no dominio, que responde 400). */
    @NotNull(message = "O estoque mínimo é obrigatório")
    private Long estoqueMinimo;
}
