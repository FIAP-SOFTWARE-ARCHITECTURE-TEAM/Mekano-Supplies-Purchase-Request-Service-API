-- RN-060-1: aprovador e momento da aprovacao da requisicao de compra.
ALTER TABLE requisicoes_compra ADD COLUMN aprovado_por VARCHAR(100);
ALTER TABLE requisicoes_compra ADD COLUMN aprovado_em TIMESTAMP;
