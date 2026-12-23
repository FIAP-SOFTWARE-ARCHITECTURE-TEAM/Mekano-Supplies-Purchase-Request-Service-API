package com.fiap.mekano.supplies.rest.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
public class BaixaManualRequest {

    @NotNull(message = "A quantidade é obrigatória")
    @Positive(message = "Quantidade deve ser maior que zero")
    private Long quantidade;

    @NotBlank(message = "O motivo da baixa é obrigatório")
    @Size(max = 255, message = "O motivo deve ter no máximo 255 caracteres")
    private String motivo;
}
