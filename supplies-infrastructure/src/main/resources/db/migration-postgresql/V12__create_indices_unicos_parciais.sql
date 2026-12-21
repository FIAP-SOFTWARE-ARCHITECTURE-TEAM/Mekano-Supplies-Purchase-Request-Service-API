-- Indices unicos parciais (somente PostgreSQL; o H2 dos testes nao suporta clausula WHERE em indice).

-- RN-038-4 (CR-005): no maximo uma requisicao ESTOQUE_MINIMO pendente (ABERTA ou ENVIADA) por peca.
CREATE UNIQUE INDEX ux_requisicoes_minimo_pendente
    ON requisicoes_compra (peca_uuid)
    WHERE motivo = 'ESTOQUE_MINIMO' AND status IN ('ABERTA', 'ENVIADA');

-- RN-040-1: uma nota fiscal ATIVA por requisicao (nova nota so apos cancelar a anterior).
CREATE UNIQUE INDEX ux_nf_entradas_requisicao_ativa
    ON nf_entradas (requisicao_uuid)
    WHERE status = 'ATIVA';
