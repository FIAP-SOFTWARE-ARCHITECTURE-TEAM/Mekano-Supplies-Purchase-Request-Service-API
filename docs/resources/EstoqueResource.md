# EstoqueResource — API interna de estoque

**Código:** `supplies-rest/src/main/java/com/fiap/mekano/supplies/rest/api/EstoqueResource.java`
**Base:** `http://localhost:8082/api/v4` (`quarkus.rest.path=/api/v4`)
**Path do resource:** `/internal/estoque`
**Porta de entrada:** `EstoqueServicePort` → `EstoqueService`
**Tabelas:** `estoque` (saldo) e `movimentos_estoque` (ledger)

---

## 1. Finalidade

Este resource é a **única porta de entrada HTTP para alterar ou consultar o estoque**. O estoque saiu da entidade `Peca` do monólito e passou a pertencer ao Supplies (ADR-003); o Registry guarda apenas o catálogo. Qualquer microsserviço que precise reservar, liberar, consumir, creditar ou apenas consultar saldo deve chamar aqui — não deve escrever em `estoque` diretamente.

> **Autenticação (RN-046):** JWT EdDSA do Mekano-Serverless (`Authorization: Bearer`). `POST /internal/estoque/movimentos` é **somente almoxarife** (ERR-073; o administrador não herda); `GET /internal/estoque/{pecaUuid}` e `/abaixo-minimo` aceitam almoxarife, administrador e tokens de serviço. Sem token → `401` (ERR-070); perfil sem permissão → `403`.

---

## 2. Endpoints

| Método | Path completo | Sucesso | Erros | Efeito |
|---|---|---|---|---|
| `POST` | `/api/v4/internal/estoque/movimentos` | `201` (aplicado) / `200` (repetido) | `400`, `409` | Aplica o movimento ao saldo e grava uma linha no ledger |
| `GET` | `/api/v4/internal/estoque/{pecaUuid}` | `200` | `400` | Retorna o saldo; **cria a linha com zeros se ela não existir** (sem movimento) |
| `GET` | `/api/v4/internal/estoque/abaixo-minimo?page=0&size=20` | `200` | — | Lista peças com `estoqueMinimo != null` e `disponivel <= estoqueMinimo` |
| `PUT` | `/api/v4/estoque/{pecaUuid}/minimo` | `200` | `400` (ERR-012), `404` | Define o estoque mínimo (>= 0) e reavalia; abre `ESTOQUE_MINIMO` se `disponivel < mínimo` e não houver pendente (`EstoqueGestaoResource`, almoxarife/administrador) |
| `POST` | `/api/v4/estoque/{pecaUuid}/baixas` | `201` | `400` (ERR-013), `403` (ERR-073), `404`, `409` (ERR-062) | Baixa manual `{quantidade, motivo}`: `DEBITO` com origem `AJUSTE`, **somente almoxarife** (RN-037) |

Paginação: `page` default `0`, `size` default `20`, **máximo `100`** (valores acima são limitados, não geram erro; `size <= 0` cai para `20`).

---

## 3. DTOs de entrada

### `MovimentarEstoqueRequest` (corpo do `POST /movimentos`)

| Campo | Tipo | Validação | Observação |
|---|---|---|---|
| `pecaUuid` | `UUID` | `@NotNull` | Referência lógica à peça do Registry (sem FK) |
| `tipo` | `TipoMovimentoEstoque` | `@NotNull` | `CREDITO`, `DEBITO`, `RESERVA`, `LIBERACAO`, `CONSUMO` |
| `quantidade` | `Long` | `@NotNull`, `@Positive` | Sempre positiva; o `tipo` define o sinal |
| `origem` | `OrigemMovimentoEstoque` | `@NotNull` | Quem pediu o movimento |
| `referenciaUuid` | `UUID` | opcional | UUID do agregado de origem (NF, orçamento, OS) |
| `idempotencyKey` | `String` | `@NotBlank`, `@Size(max=200)` | Chave única no ledger; veja §7 |

`EstoqueDtoMapper.toCommand()` converte para `MovimentarEstoqueCommand(pecaUuid, tipo, quantidade, origem, referenciaUuid, idempotencyKey)`. O `motivo` não existe neste DTO.

```json
{
  "pecaUuid": "55555555-5555-5555-5555-555555555555",
  "tipo": "RESERVA",
  "quantidade": 4,
  "origem": "EXTERNO",
  "referenciaUuid": "77777777-7777-7777-7777-777777777777",
  "idempotencyKey": "orcamento:77777777-7777-7777-7777-777777777777:55555555-5555-5555-5555-555555555555:RESERVA"
}
```

> A `idempotencyKey` acima é uma **convenção sugerida** para o futuro serviço de Orçamento. O serviço não valida formato — apenas não vazio e até 200 caracteres.

### Query params do `GET /abaixo-minimo`

`page` e `size` (ver §2). Não há filtro por peça neste endpoint; para uma peça específica use `GET /{pecaUuid}` e compare `disponivel` com `estoqueMinimo`.

---

## 4. DTOs de saída

### `MovimentoEstoqueResponse` — retorno do `POST /movimentos`

| Campo | Tipo | Significado |
|---|---|---|
| `uuid` | `UUID` | UUID do movimento gravado |
| `pecaUuid` | `UUID` | Peça movimentada |
| `tipo` | `TipoMovimentoEstoque` | Tipo aplicado |
| `quantidade` | `long` | Quantidade positiva informada |
| `saldoAtualApos` | `long` | Saldo físico após o movimento |
| `saldoReservadoApos` | `long` | Saldo reservado após o movimento |
| `origem` | `OrigemMovimentoEstoque` | Origem informada |
| `referenciaUuid` | `UUID` | Agregado de origem (pode ser `null`) |
| `idempotencyKey` | `String` | Chave usada |
| `createdAt` | `LocalDateTime` | ISO-8601 |
| `idempotente` | `boolean` | `true` = chave já existia, saldo **não** foi alterado |
| `reservaPendente` | `boolean` | `true` quando uma `RESERVA` não tinha saldo suficiente (RN-011); o serviço abriu requisição `ORDEM_SERVICO` com o faltante (exige `referenciaUuid` = OS) |
| `quantidadeFaltante` | `long` | Parte da reserva sem cobertura (`0` quando não há pendência ou na repetição idempotente) |

```json
{
  "uuid": "cccccccc-cccc-cccc-cccc-cccccccccccc",
  "pecaUuid": "55555555-5555-5555-5555-555555555555",
  "tipo": "RESERVA",
  "quantidade": 4,
  "saldoAtualApos": 10,
  "saldoReservadoApos": 4,
  "origem": "EXTERNO",
  "referenciaUuid": "77777777-7777-7777-7777-777777777777",
  "idempotencyKey": "orcamento:...:RESERVA",
  "createdAt": "2026-11-29T10:00:00",
  "idempotente": false,
  "reservaPendente": false,
  "quantidadeFaltante": 0
}
```

### `EstoqueResponse` — retorno do `GET /{pecaUuid}`

`uuid`, `pecaUuid`, `saldoAtual`, `saldoReservado`, **`disponivel`** (`saldoAtual - saldoReservado`, calculado no mapper), `estoqueMinimo` (pode ser `null`), `version`, `createdAt`, `updatedAt`.

### `EstoquePageResponse` — retorno do `GET /abaixo-minimo`

`content: EstoqueResponse[]`, `page`, `size`, `totalElements`, `totalPages`.

---

## 5. Models e enums — por que cada tipo/origem existe

### `TipoMovimentoEstoque`

| Valor | Efeito em `Estoque.aplicar()` | Por que existe / quem consome |
|---|---|---|
| `CREDITO` | `saldoAtual += qtd` | Existe para a **NF de entrada** creditar o estoque no mesmo ato do registro. Também atende seed/ajustes manuais. Hoje é gerado internamente por `NfEntradaService` (`origem=NF_ENTRADA`). |
| `DEBITO` | `saldoAtual -= qtd` (falta saldo → `409`) | Existe para o **estorno da NF cancelada** e para saídas que não passaram por reserva. No monólito era `PecaRepositoryPort.debitarSaldo(...)`; aqui virou movimento com `origem=NF_ENTRADA_CANCELAMENTO` ou `AJUSTE`. |
| `RESERVA` | `saldoReservado += qtd` | Existe pois, ao **aprovar um Orçamento**, a OS precisa separar as peças sem baixar o saldo físico. É o equivalente a `PecaRepositoryPort.reservarSaldo(...)` do monólito (RF13). `disponivel = saldoAtual - saldoReservado` mostra o que sobrou. |
| `LIBERACAO` | `saldoReservado -= qtd` (reserva insuficiente → `409`) | Existe pois um **Orçamento pode ser reprovado, cancelado ou expirar**, e a reserva precisa voltar ao disponível sem mexer no saldo físico. Equivale a `liberarReserva(...)` no monólito. |
| `CONSUMO` | `saldoAtual -= qtd` **e** `saldoReservado -= qtd` | Existe pois, ao **iniciar a execução da Ordem de Serviço**, a peça reservada é efetivamente baixada. Faz as duas subtrações em um único movimento/rótulo (RF16). Exige saldo físico **e** reserva suficientes. |

**Atenção para OS/Orçamento:** `RESERVA` **não** valida `disponivel` — ele pode ficar negativo. Se o serviço consumidor precisa garantir disponibilidade, deve fazer `GET /{pecaUuid}` antes de reservar. Já `CONSUMO` exige que a reserva correspondente exista; reserve antes de consumir.

### `OrigemMovimentoEstoque`

| Valor | Status de uso | Significado |
|---|---|---|
| `NF_ENTRADA` | **Em uso** | Crédito gerado pelo registro da NF (`sufixo=CREDITO`) |
| `NF_ENTRADA_CANCELAMENTO` | **Em uso** | Estorno gerado pelo cancelamento da NF (`sufixo=ESTORNO`) |
| `REQUISICAO_COMPRA` | Reservado | Previsto para movimentos ligados a requisição. Hoje a criação de requisição apenas chama `obterOuCriar` (linha com saldo 0), **sem** gravar movimento. |
| `SEED` | Reservado | Carga inicial. Hoje a migration `V6` insere direto em `estoque`, sem linha no ledger. |
| `AJUSTE` | Reservado | Correções manuais de inventário (`DEBITO`/`CREDITO`) |
| `EXTERNO` | **Use para OS/Orçamento** | Como não existem origens `ORDEM_SERVICO` ou `ORCAMENTO` no enum, o consumidor externo envia `EXTERNO` e identifica seu agregado em `referenciaUuid`. |

`MovimentoEstoque` guarda ainda `saldoAtualApos`, `saldoReservadoApos` e `idempotencyKey`, formando o ledger auditável que o monólito não tinha.

---

## 6. Fluxo interno

```mermaid
sequenceDiagram
    participant C as Orçamento / OS (futuro)
    participant R as EstoqueResource
    participant M as EstoqueDtoMapper
    participant S as EstoqueService
    participant RP as EstoqueRepositoryImpl
    participant MP as MovimentoEstoqueRepositoryImpl
    participant DB as mekano_supplies

    C->>R: POST /internal/estoque/movimentos
    R->>M: toCommand(request)
    M-->>R: MovimentarEstoqueCommand
    R->>S: movimentar(command)
    S->>MP: findByIdempotencyKey (1º check)
    S->>RP: findOrCreateAndLock(pecaUuid) [PESSIMISTIC_WRITE]
    S->>MP: findByIdempotencyKey (2º check)
    S->>S: Estoque.aplicar(tipo, quantidade)
    S->>RP: save(estoque) → version++
    S->>MP: save(movimento) → INSERT ledger
    S-->>R: MovimentoEstoqueResult(movimento, idempotente)
    R-->>C: 201 (novo) ou 200 (repetido)
```

Regras de execução:

- `movimentar` é `@Transactional`: saldo e ledger são gravados juntos; falha = rollback total.
- `findOrCreateAndLock` usa `INSERT ... ON CONFLICT DO NOTHING` (PostgreSQL) / `MERGE` (H2) e depois `LockModeType.PESSIMISTIC_WRITE`. Ou seja, **concorrência é serializada por peça**.
- `version` é incrementada a cada movimento (`Math.incrementExact`); overflow → `409`.
- O ledger tem `UNIQUE (idempotency_key)`; a constraint também protege contra corrida entre os dois checks.

---

## 7. Idempotência e erros

| Situação | Resposta |
|---|---|
| Mesma `idempotencyKey`, mesmos `pecaUuid/tipo/quantidade/origem/referenciaUuid` | `200` com `idempotente=true`, saldo intacto |
| Mesma `idempotencyKey`, dados diferentes | `409` (`estoque.idempotency.conflito`) |
| `DEBITO`/`CONSUMO` com `saldoAtual` insuficiente | `409` (`estoque.saldo.insuficiente`) |
| `LIBERACAO`/`CONSUMO` com `saldoReservado` insuficiente | `409` (`estoque.reserva.insuficiente`) |
| Soma estoura `long` | `409` (`estoque.saldo.limite`) |
| Campo obrigatório ausente / quantidade ≤ 0 / chave > 200 | `400` |
| Violação da constraint única no `INSERT` do ledger | convertida para `409` |

Erros seguem **RFC 7807** (`application/problem+json`) via `ApiExceptionMapper` / `ProblemDetail`.

**Convenção sugerida de chave** (não obrigatória, mas garante unicidade por agregado+peça+operação):

- Orçamento aprova: `orcamento:<orcamentoUuid>:<pecaUuid>:RESERVA`
- Orçamento reprovado/cancelado: `orcamento:<orcamentoUuid>:<pecaUuid>:LIBERACAO`
- OS inicia execução: `os:<osUuid>:<pecaUuid>:CONSUMO`
- OS cancelada após reserva: `os:<osUuid>:<pecaUuid>:LIBERACAO`
- Ajuste manual: `ajuste:<uuidOperacao>:<pecaUuid>:<TIPO>`

---

## 8. Quem consome qual endpoint

> Esta é a seção de integração para os futuros microsserviços de **Ordem de Serviço** e **Orçamento**.

| Consumidor | Cenário | Endpoint / operação | `tipo` | `origem` | `referenciaUuid` |
|---|---|---|---|---|---|
| Orçamento | Validar peças antes de aprovar | `GET /internal/estoque/{pecaUuid}` | — | — | — |
| Orçamento | Aprovar orçamento e separar peças | `POST /internal/estoque/movimentos` | `RESERVA` | `EXTERNO` | `orcamentoUuid` |
| Orçamento | Reprovar/cancelar/expirar e devolver reserva | `POST /internal/estoque/movimentos` | `LIBERACAO` | `EXTERNO` | `orcamentoUuid` |
| Ordem de Serviço | Iniciar execução (baixar físico + reserva) | `POST /internal/estoque/movimentos` | `CONSUMO` | `EXTERNO` | `osUuid` |
| Ordem de Serviço | Cancelar OS que já havia reservado | `POST /internal/estoque/movimentos` | `LIBERACAO` | `EXTERNO` | `osUuid` |
| Ordem de Serviço / Alerta | Descobrir peças para repor | `GET /internal/estoque/abaixo-minimo` | — | — | — |
| NF de entrada (interno, sem HTTP) | Registrar / estornar NF | `EstoqueServicePort.movimentar(...)` | `CREDITO` / `DEBITO` | `NF_ENTRADA` / `NF_ENTRADA_CANCELAMENTO` | `nfUuid` |

Sequência típica Orçamento → OS:

```text
GET  /internal/estoque/{pecaUuid}            → confirma disponivel
POST /internal/estoque/movimentos  RESERVA   → Orçamento aprovado
POST /internal/estoque/movimentos  CONSUMO   → OS iniciou execução
(se cancelar) POST /internal/estoque/movimentos  LIBERACAO
```

Se não houver disponível, o Orçamento deve gerar uma requisição de compra (em `RequisicaoCompraResource.md`) em vez de reservar — é o fluxo `CMD1` do EventStorming do monólito.

---

## 9. Relação com o monólito `Mekano-API`

| Monólito | Supplies (Fase 4) |
|---|---|
| `Peca` guardava `saldoAtual`, `saldoReservado`, `estoqueMinimo` | `Estoque` com `peca_uuid` lógico, `version` e ledger próprio |
| `PecaRepositoryPort.creditarSaldo/debitarSaldo/reservarSaldo/debitarSaldoReservado/liberarReserva` | Um único `POST /movimentos` com `tipo` + `origem` + idempotência |
| RF13: aprovar orçamento reserva peças | `RESERVA` |
| RF16: iniciar execução baixa peças reservadas | `CONSUMO` |
| RF15: NF registra e atualiza saldo | `CREDITO` com `origem=NF_ENTRADA` |
| `listarAbaixoEstoqueMinimo()` | `GET /abaixo-minimo` |

Os enums `TipoMovimentoEstoque`/`OrigemMovimentoEstoque` **não existiam literalmente no monólito** — eles modelam, no Supplies, os comportamentos acima e dão rastreabilidade ao ledger. ARFs/eventos de domínio (`EventStorming_Mermaid.md`: “Peças/Insumos disponíveis reservados”, “Atualiza Saldo do Estoque”) são a fonte da justificativa.

---

## 10. Fontes

- `supplies-rest/.../EstoqueResource.java`, `dto/MovimentarEstoqueRequest.java`, `dto/MovimentoEstoqueResponse.java`, `dto/EstoqueResponse.java`, `mapper/EstoqueDtoMapper.java`
- `supplies-application/.../EstoqueService.java`
- `supplies-domain/.../Estoque.java`, `MovimentoEstoque.java`, `TipoMovimentoEstoque.java`, `OrigemMovimentoEstoque.java`
- `supplies-infrastructure/.../repository/EstoqueRepositoryImpl.java`, `MovimentoEstoqueRepositoryImpl.java`, `db/migration/V4__create_movimentos_estoque.sql`, `V6__seed_estoque_inicial.sql`
- `docs/adr/ADR-003-ownership-estoque.md`, `docs/adr/ADR-005-idempotencia-estoque.md`, `docs/04-contratos-api.md`
- `Mekano-API/docs/MEKANO_DOCUMENTATION.md` (RF13/RF15/RF16), `docs/EventStorming_Mermaid.md`, `mekano-domain/.../Peca.java`, `mekano-domain/.../port/out/PecaRepositoryPort.java`
