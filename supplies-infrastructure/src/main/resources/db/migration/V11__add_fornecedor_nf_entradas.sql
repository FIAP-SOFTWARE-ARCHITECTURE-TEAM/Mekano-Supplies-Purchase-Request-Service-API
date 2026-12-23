-- RN-041-1: nome do fornecedor na nota fiscal; a nota nao guarda CNPJ do fornecedor (ADR-016).
ALTER TABLE nf_entradas ADD COLUMN fornecedor_nome VARCHAR(150);

UPDATE nf_entradas SET fornecedor_nome = 'Fornecedor nao informado' WHERE fornecedor_nome IS NULL;

ALTER TABLE nf_entradas ALTER COLUMN fornecedor_nome SET NOT NULL;
