-- RN-038-4 (CR-005): PECA_UUID so para requisicao ESTOQUE_MINIMO de uma unica peca.
-- O indice unico parcial ux_requisicoes_minimo_pendente (PostgreSQL) esta em db/migration-postgresql/V12.
ALTER TABLE requisicoes_compra ADD COLUMN peca_uuid UUID;

UPDATE requisicoes_compra
   SET peca_uuid = (SELECT i.peca_uuid
                      FROM itens_requisicao_compra i
                     WHERE i.requisicao_uuid = requisicoes_compra.uuid)
 WHERE motivo = 'ESTOQUE_MINIMO'
   AND (SELECT COUNT(*)
          FROM itens_requisicao_compra i
         WHERE i.requisicao_uuid = requisicoes_compra.uuid) = 1;

CREATE INDEX ix_requisicoes_compra_peca_uuid ON requisicoes_compra (peca_uuid);
