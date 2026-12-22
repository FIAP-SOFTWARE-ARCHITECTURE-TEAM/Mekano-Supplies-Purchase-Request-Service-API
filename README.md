# Mekano Supplies Purchase Request Service API

API de **estoque, requisição de compra e NF de entrada** do projeto **Mekano** — **Sprint 5**.

> **Status atual:** features das Sprints 1–4 implementadas. Requisições, transições,
> movimentos idempotentes, consulta de estoque e NF de entrada com crédito/estorno
> estão implementados. A Sprint 5 cobre testes e Postman.

> **Prefixo de todos os endpoints:** `/api/v4`
>
> Exemplo: `GET http://localhost:8082/api/v4/requisicoes-compra`

---

## 1. O que este serviço faz

O Supplies é o serviço de **suprimentos e inventário** do Mekano. Ele é responsável por:

- **Estoque** de peças/insumos:
  - saldo atual;
  - saldo reservado;
  - estoque mínimo;
  - movimentos (`CREDITO`, `DEBITO`, `RESERVA`, `LIBERACAO`, `CONSUMO`);
  - consulta de peças abaixo do mínimo.
- **Requisição de compra**:
  - criar;
  - enviar;
  - receber;
  - cancelar;
  - listar;
  - buscar.
- **NF de entrada**:
  - registrar;
  - listar;
  - buscar;
  - cancelar (com estorno de estoque).
- **API interna de estoque** para consumidores atuais e futuros (Ordem de Serviço e Orçamento):
  reserva, liberação, consumo e consulta de saldo.

### Estoque e ciclo da requisição

- Movimentos `CREDITO`, `DEBITO`, `RESERVA`, `LIBERACAO` e `CONSUMO` registrados
  em ledger com chave idempotente.
- Débitos serializados por lock pessimista na linha do estoque.
- A criação da requisição inicializa linhas de estoque; o recebimento não credita
  saldo. O crédito acontece no registro da NF de entrada (já implementado).
- Contratos: [`docs/04-contratos-api.md`](docs/04-contratos-api.md).
- Guia de integração: [`docs/resources/EstoqueResource.md`](docs/resources/EstoqueResource.md).

## 2. O que este serviço NÃO faz

- Cadastro de clientes, veículos, peças (catálogo) e serviços — pertence ao `Mekano-Registry-Service-API`;
- Ordens de serviço, orçamentos, pagamentos, WhatsApp e autenticação.

---

## 3. Mudança de escopo: estoque saiu do Registry e veio para o Supplies

No monólito, o saldo ficava na entidade `Peca`. Nesta fase, a decisão foi separar:

- **Registry** = catálogo da peça (`codigo`, `descricao`, `valorUnitario`);
- **Supplies** = estoque (`saldo_atual`, `saldo_reservado`, `estoque_minimo`) e movimentos.

Motivos principais:

1. A NF de entrada precisa **creditar estoque na mesma transação** em que é salva. Com o estoque no Supplies, isso é **ACID local**, sem transação distribuída, sem flag `estoque_creditado` e sem endpoint de reprocessamento.
2. O cancelamento da NF precisa **estornar estoque localmente**, com rollback simples.
3. A reposição por estoque mínimo e a requisição de compra ficam no mesmo serviço.
4. O Registry permanece um CRUD de catálogo, sem acoplamento com o fluxo de compras.

Consequências:

- O Supplies referencia a peça por `peca_uuid` (sem FK cross-database).
- O Supplies cria a linha de estoque sob demanda (`obterOuCriar`).
- O catálogo é validado via `POST /api/v4/internal/pecas/batch` no Registry.
- O seed do Registry cria o catálogo; o seed do Supplies cria o estoque inicial.

Explicação completa em [`docs/adr/ADR-003-ownership-estoque.md`](docs/adr/ADR-003-ownership-estoque.md).

---

## 4. Stack

| Item | Versão/uso |
|---|---|
| Java | 17 |
| Quarkus | 3.36.0 |
| Maven | Multi-módulo (wrapper) |
| PostgreSQL | 16 |
| Flyway | Migrations |
| Hibernate ORM / Panache | Persistência |
| MapStruct | Mapeamento |
| Lombok | Redução de boilerplate |
| SmallRye OpenAPI | Swagger/OpenAPI |
| MicroProfile REST Client | Integração com o Registry |
| JUnit 5 / AssertJ / Mockito / RestAssured / WireMock | Testes |

## 5. Arquitetura

```text
supplies-rest            (Quarkus app / resources / DTOs)
  ├── supplies-application (services / use cases)
  ├── supplies-infrastructure (JPA / repos / mappers / migrations / client)
  └── supplies-domain (models / VOs / ports / exceptions)
```

- Pacotes base: `com.fiap.mekano.supplies.*`
- Prefixo REST: `quarkus.rest.path=/api/v4`
- Banco: `mekano_supplies`
- Porta da API: `8082`
- Porta do PostgreSQL: `5434`
- Dependência externa: Registry em `http://localhost:8081/api/v4`

Detalhes em [`docs/01-arquitetura.md`](docs/01-arquitetura.md).

---

## 6. Como rodar localmente

### 6.1 Pré-requisitos

- Java 17
- Docker Desktop
- Maven Wrapper (`./mvnw` / `mvnw.cmd`)
- Registry rodando (para validação de peças)

### 6.2 Subir o Registry primeiro

```bash
cd ../Mekano-Registry-Service-API
docker compose up -d --build
```

### 6.3 Subir o Supplies

```bash
docker compose up -d --build
```

A API ficará disponível em:

- API: `http://localhost:8082/api/v4`
- Swagger UI: `http://localhost:8082/q/swagger-ui`
- Health: `http://localhost:8082/q/health`
- Métricas: `http://localhost:8082/q/metrics`

### 6.4 Rodar em modo dev (Maven)

```bash
docker compose up -d supplies-db
./mvnw quarkus:dev -pl supplies-rest -am
```

Windows:

```powershell
docker compose up -d supplies-db
.\mvnw.cmd quarkus:dev -pl supplies-rest -am
```

### 6.5 Resetar banco e reaplicar migrations/seed

```bash
docker compose down -v
docker compose up -d --build
```

> As migrations são **finais** (sem migrations de correção). Durante a fase acadêmica, alterações de schema devem ser feitas na migration original e o volume recriado.

### 6.6 Testes automatizados

Os testes usam **H2 em memória (modo PostgreSQL)**, sem depender de Docker:

```bash
./mvnw -B -ntp verify
```

- `MigrationSmokeTest` aplica `V1`–`V6` do zero via Flyway; o banco real é validado no CI/Compose pelo Newman.
- Testes de contrato do client do Registry usam **WireMock**.
- Com Registry e Supplies no ar, a suíte funcional roda via Newman:

```bash
newman run docs/postman/Mekano-Supplies.postman_collection.json \
  -e docs/postman/Mekano-Supplies.local.postman_environment.json \
  --reporters cli
```

- O CI (`.github/workflows/ci.yml`) faz `./mvnw -B -ntp verify`, sobe os dois stacks com Docker Compose e publica `newman/report.xml` junto com os relatórios JaCoCo.
- O cenário E2E com os serviços reais também está documentado no README do Registry e pode ser executado pelo script `scripts/Test-RegistrySuppliesE2E.ps1` do repositório Registry.
- Testes REST usam `@InjectMock` do `PecaCatalogPort` e RestAssured.

---

## 7. Banco de dados e DBeaver

Após subir os containers:

| Configuração | Valor |
|---|---|
| Driver | PostgreSQL |
| Host | `localhost` |
| Porta | `5434` |
| Database | `mekano_supplies` |
| Usuário | `mekano` |
| Senha | `mekano` |

Passo a passo no DBeaver:

1. **Database → New Database Connection → PostgreSQL**.
2. Preencha host, porta, database, usuário e senha conforme a tabela.
3. Teste a conexão e finalize.
4. As tabelas estarão no schema `public`.

Detalhes em [`docs/06-operacao-local.md`](docs/06-operacao-local.md).

---

## 8. Seed inicial

> **Implementado.** A migration `V6__seed_estoque_inicial.sql` aplica o estoque
> das peças do seed do Registry. Ela é idempotente (`WHERE NOT EXISTS`) e
> compatível com PostgreSQL e com o H2 usado no smoke test de migrations:

| Peça | UUID | saldo_atual | saldo_reservado | estoque_minimo |
|---|---|---|---|---|
| `PEA-001` | `55555555-5555-5555-5555-555555555555` | 10 | 0 | 2 |
| `PEA-002` | `66666666-6666-6666-6666-666666666666` | 5 | 0 | 3 |

> O catálogo das peças é criado pelo Registry (`V5__seed_dados_iniciais.sql`). O Supplies cria apenas o estoque correspondente.

---

## 9. Endpoints

### 9.1 Públicos — implementados

| Método | Endpoint | Descrição |
|---|---|---|
| POST | `/api/v4/requisicoes-compra` | Cria requisição `ABERTA` com `motivo=ESTOQUE_MINIMO` |
| GET | `/api/v4/requisicoes-compra` | Lista com filtros (`status`, `motivo`, `pecaUuid`) e paginação |
| GET | `/api/v4/requisicoes-compra/{uuid}` | Busca por UUID |
| POST | `/api/v4/requisicoes-compra/{uuid}/enviar` | `ABERTA → ENVIADA` |
| POST | `/api/v4/requisicoes-compra/{uuid}/receber` | `COMPRA_APROVADA → PRODUTO_RECEBIDO` (RN-044) |
| POST | `/api/v4/requisicoes-compra/{uuid}/cancelar` | `ABERTA → CANCELADA` |
| POST | `/api/v4/nf-entrada` | Registra NF `ATIVA` + credita estoque |
| GET | `/api/v4/nf-entrada` | Lista com filtros |
| GET | `/api/v4/nf-entrada/{uuid}` | Busca NF + itens + movimentos |
| POST | `/api/v4/nf-entrada/{uuid}/cancelar` | `ATIVA → CANCELADA` + estorna estoque |

### 9.2 Internos — implementados

| Método | Endpoint | Descrição |
|---|---|---|
| POST | `/api/v4/internal/estoque/movimentos` | Movimenta estoque com idempotência |
| GET | `/api/v4/internal/estoque/{pecaUuid}` | Consulta saldo |
| GET | `/api/v4/internal/estoque/abaixo-minimo` | Lista peças abaixo do mínimo |

## 9.3 Gestão do estoque (almoxarife)

| Método | Endpoint | Perfis | Descrição |
|---|---|---|---|
| PUT | `/api/v4/estoque/{pecaUuid}/minimo` | `almoxarife`, `administrador` | Define o estoque mínimo e reavalia na hora (RN-038) |
| POST | `/api/v4/estoque/{pecaUuid}/baixas` | **só** `almoxarife` | Baixa manual: `DEBITO` com origem `AJUSTE` (RN-037) |
| POST | `/api/v4/requisicoes-compra/{uuid}/aprovar` | **só** `administrador` | `ABERTA`/`ENVIADA → COMPRA_APROVADA`, registra quem e quando (RN-060) |

---

## 9.4 Saga coreografada (RN-049)

O Supplies participa da saga da OS por **eventos**, sem chamada síncrona entre os serviços. Cada serviço
reage aos eventos dos outros e publica os seus; não há orquestrador.

| Entrada (fila `supplies-os-events.fifo`, nome proposto) | Efeito no Supplies |
|---|---|
| `ReservaPecasSolicitada` | Valida as peças no Registry; se alguma estiver inexistente/inativa, publica `ReservaPecasRecusada` e **não reserva nada**. Senão reserva tudo (RN-010) e abre requisição `ORDEM_SERVICO` pelo faltante (RN-011) |
| `OSFinalizada` | Converte o reservado da OS em `CONSUMO` (RN-036) |
| `OSCancelada` | Libera o reservado e devolve o já consumido (RN-036, RN-004) |
| `OsTransitioned` (`FINALIZADA → EM_EXECUCAO`) | Compensação: devolve o consumo e reserva de novo (RN-014) |

| Saída (outbox, `os-inbound.fifo`) | Quando |
|---|---|
| `ReservaPecasRecusada` | Reserva recusada por peça inexistente ou inativa (RN-043) |

Regras de operação:

- **Idempotência:** cada evento é registrado em `processed_events` (por `eventId`) na **mesma transação** da
  mudança de estoque; repetição vira `DUPLICADO` e não altera nada (RN-047).
- **Outbox transacional:** a saída é gravada em `outbox_events` e enviada por um job (`OutboxRelayJob`) com
  `MessageGroupId = osUuid` e `MessageDeduplicationId = eventId`; 10 falhas marcam `FAILED`.
- **Mensagem inválida** (JSON ilegível, `eventId`/`osUuid` ausentes) vai **direto à DLQ**; falha de
  processamento deixa a mensagem na fila e a *redrive policy* a leva à DLQ após `max-receive-count`
  tentativas, contando a métrica `supplies.events.falha.definitiva` (RN-047, RN-048).
- Consumidor e relay vêm **desligados** (`SUPPLIES_SQS_CONSUMER_ENABLED`, `SUPPLIES_OUTBOX_RELAY_ENABLED`);
  filas por `SUPPLIES_INBOUND_QUEUE_URL`, `SUPPLIES_INBOUND_DLQ_URL` e `OS_INBOUND_QUEUE_URL`.
- **Fora deste repositório:** as filas, a DLQ, a *redrive policy* e as permissões IAM (Terraform) e a publicação
  dos eventos pela OS, Billing e Execution.

---

Contratos completos em [`docs/04-contratos-api.md`](docs/04-contratos-api.md).
Guias por resource: [`EstoqueResource`](docs/resources/EstoqueResource.md),
[`NfEntradaResource`](docs/resources/NfEntradaResource.md) e
[`RequisicaoCompraResource`](docs/resources/RequisicaoCompraResource.md).

---

## 10. Perfis e autenticação (RN-046)

O serviço só **valida** o JWT EdDSA emitido pelo Mekano-Serverless (`iss` e `aud` = `mekano-api`, claims `sub` e `groups`). A chave **pública** vem do ambiente (`JWT_PUBLIC_KEY_LOCATION`, padrão `/deployments/certs/publicKey.pem`); nenhuma chave é versionada. Todo endpoint exige perfil explícito.

| Endpoint | Perfis |
|---|---|
| Requisições de compra (criar, listar, enviar, receber, cancelar) | `almoxarife`, `administrador` (criar também aceita `service:*`) |
| `POST /requisicoes-compra/{uuid}/aprovar` | **só** `administrador` (RN-060) |
| NF de entrada | `almoxarife`, `administrador` |
| `PUT /estoque/{peca}/minimo` | `almoxarife`, `administrador` |
| `POST /estoque/{peca}/baixas` e `POST /internal/estoque/movimentos` | **só** `almoxarife` (RN-037) |
| `GET /internal/estoque/**` | `almoxarife`, `administrador`, `service:*` |

Sem token ou token inválido: 401 (ERR-070). Perfil sem permissão: 403 (ERR-071; ERR-072 na aprovação; ERR-073 na baixa).

---

## 11. Testes e Postman

- Testes unitarios, de integracao, REST (com JWT EdDSA gerado em tempo de teste), contrato e concorrencia. Cobertura medida com JaCoCo (`./mvnw verify`).
- **Gate de cobertura:** `jacoco:check` no `verify` falha o build se a cobertura de linhas de qualquer modulo ficar abaixo de 80% (`jacoco.line.minimum` no `pom.xml`). Evidencia do ultimo `./mvnw verify` (cobertura de linhas, `@QuarkusTest` incluidos): domain 83,4% (347/416), application 94,7% (466/492), infrastructure 92,5% (620/670), rest 90,1% (245/272). Testes: 39 + 78 + 66 + 50 = 233, todos verdes.
- Testes `@QuarkusTest` usam porta HTTP aleatoria (`quarkus.http.test-port=0`), sem conflito com o Registry local em 8081.
- **Sprint 5 (atual):**
  - dominio: `RequisicaoCompraTest`, `NfEntradaTest`, `ItemRequisicaoCompraTest`, `EstoqueTest`, `MovimentoEstoqueTest`;
  - application: `RequisicaoCompraServiceTest`, `NfEntradaServiceTest`, `EstoqueServiceTest`;
  - infrastructure: `RequisicaoCompraRepositoryImplTest`, `NfEntradaRepositoryImplTest`, `EstoqueRepositoryImplTest`, `MovimentoEstoqueRepositoryImplTest`, `RegistryPecaCatalogAdapterTest`, `MigrationSmokeTest`;
  - REST: `RequisicaoCompraResourceTest`, `NfEntradaResourceTest`, `EstoqueResourceTest`, health check.
- Postman: `docs/postman/Mekano-Supplies.postman_collection.json` + `docs/postman/Mekano-Supplies.local.postman_environment.json`.
- Auditoria/FaultTolerance do monolito: gap explicito documentado em `docs/05-testes-e-postman.md` (sem infraestrutura equivalente no Supplies).
- Estrategia completa em [`docs/05-testes-e-postman.md`](docs/05-testes-e-postman.md).

---

## 12. Branches e fluxo de entrega

| Branch | Sprint | Objetivo |
|---|---|---|
| `start` | Sprint 0 | Estrutura inicial, docs, README, `.gitignore`, POM, compose e CI |
| `feature/sprint-1-requisicoes-compra` | Sprint 1 | Requisição de compra (criar/listar/buscar) |
| `feature/sprint-2-estoque-ciclo-requisicao` | Sprint 2 | Estoque, movimentos e ciclo da requisição |
| `feature/sprint-3-nf-entrada` | Sprint 3 | NF de entrada e cancelamento com estorno |
| `feature/sprint-4-integracao-entrega` | Sprint 4 | Integração, hardening e release |
| `test/sprint-5-testes-e-postman` | Sprint 5 | Migração/organização dos testes e Postman |

Regras:

- **Nunca** push direto em `main`.
- Cada sprint = uma branch + PR para `main`.
- Exceção única: commit inicial vazio em `main` para viabilizar o primeiro PR.
- Merge somente com CI verde.

Plano detalhado em [`docs/02-plano-de-tarefas.md`](docs/02-plano-de-tarefas.md).

---

## 13. Documentação

| Documento | Conteúdo |
|---|---|
| [`docs/00-escopo.md`](docs/00-escopo.md) | Escopo, limites e mudança de escopo do estoque |
| [`docs/01-arquitetura.md`](docs/01-arquitetura.md) | Clean Architecture, módulos, dependências e banco |
| [`docs/02-plano-de-tarefas.md`](docs/02-plano-de-tarefas.md) | Sprints, branches, tarefas e critérios de aceite |
| [`docs/03-modelo-de-dados.md`](docs/03-modelo-de-dados.md) | Tabelas, migrations, seed e regras de estoque |
| [`docs/04-contratos-api.md`](docs/04-contratos-api.md) | Endpoints públicos e internos |
| [`docs/05-testes-e-postman.md`](docs/05-testes-e-postman.md) | Migração de testes e Postman |
| [`docs/06-operacao-local.md`](docs/06-operacao-local.md) | Docker, DBeaver, variáveis e troubleshooting |
| [`docs/07-decisoes-e-riscos.md`](docs/07-decisoes-e-riscos.md) | ADRs, decisões e riscos |
| [`docs/resources/EstoqueResource.md`](docs/resources/EstoqueResource.md) | Tipos/origens de movimento e qual endpoint OS/Orçamento consome |
| [`docs/resources/NfEntradaResource.md`](docs/resources/NfEntradaResource.md) | NF, crédito/estorno e DTOs reais |
| [`docs/resources/RequisicaoCompraResource.md`](docs/resources/RequisicaoCompraResource.md) | Ciclo da requisição e motivos `ESTOQUE_MINIMO`/`ORDEM_SERVICO` |
| [`docs/adr/ADR-003-ownership-estoque.md`](docs/adr/ADR-003-ownership-estoque.md) | Explicação completa da mudança de escopo do estoque |
| [`docs/adr/ADR-005-idempotencia-estoque.md`](docs/adr/ADR-005-idempotencia-estoque.md) | Idempotência e consistência do estoque |

---

## 14. Licença

Projeto acadêmico — FIAP. Uso educacional.

## Deploy (AWS / EKS)

O workflow `.github/workflows/cd.yml` roda em push na `main` e por `workflow_dispatch`: testes, imagem no GHCR, `terraform/app` e deploy no cluster `mekano-eks` (namespace `mekano`). Ele não destrói nada e para com mensagem clara se faltar pré-requisito.

Antes do primeiro deploy:

- Stacks da infra compartilhada, do OS (`terraform/app`, que cria `os-events.fifo` e `os-inbound.fifo`) e do Mekano-Serverless aplicados.
- Workflow `Infra Database (Terraform)` aplicado (segredo `mekano/prod/mekano-supplies/db`). O Flyway migra o banco na subida da aplicação.
- Valores gravados no Secrets Manager: `mekano/dev/auth/jwt-public-key` e `mekano/dev/auth/servico/supplies-purchase`.
- GitHub: variable `AWS_ROLE_ARN` e secret `GHCR_PULL_TOKEN` (PAT classic com `read:packages`). Variable `AUTH_API_URL` (output `auth_api_endpoint` do Mekano-Serverless); `REGISTRY_URL` é opcional (padrão: Service interno do Registry).
