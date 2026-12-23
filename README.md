# Mekano Supplies Purchase Request Service API

[![Quality Gate](https://sonarcloud.io/api/project_badges/measure?project=FIAP-SOFTWARE-ARCHITECTURE-TEAM_Mekano-Supplies-Purchase-Request-Service-API&metric=alert_status)](https://sonarcloud.io/summary/overall?id=FIAP-SOFTWARE-ARCHITECTURE-TEAM_Mekano-Supplies-Purchase-Request-Service-API) [![Cobertura](https://sonarcloud.io/api/project_badges/measure?project=FIAP-SOFTWARE-ARCHITECTURE-TEAM_Mekano-Supplies-Purchase-Request-Service-API&metric=coverage)](https://sonarcloud.io/summary/overall?id=FIAP-SOFTWARE-ARCHITECTURE-TEAM_Mekano-Supplies-Purchase-Request-Service-API)

Serviço de **estoque, requisição de compra e nota fiscal de entrada**: saldo, reserva, baixa, estoque mínimo e aprovação de compras. O catálogo de peças é do Registry.

**Banco: PostgreSQL (relacional, próprio).** O saldo precisa de atomicidade (tudo ou nada na reserva), lock por linha, ledger idempotente e crédito da nota fiscal na mesma transação.

Stack: Java 17, Quarkus 3.36, Maven multi-módulo, Flyway.

## Arquitetura do produto

```mermaid
flowchart LR
    U["Cliente e equipe"] -->|login| SLS["Serverless: login JWT"]
    SLS -->|REST interno| REG["Registry<br/>PostgreSQL"]
    U -->|REST com JWT| OS["OS<br/>PostgreSQL"]
    U -->|REST com JWT| BIL["Billing<br/>PostgreSQL"]
    U -->|REST com JWT| EXE["Execution<br/>DynamoDB"]
    U -->|REST com JWT| REG
    U -->|REST com JWT| SUP["Supplies<br/>PostgreSQL"]
    OS -->|"SNS os-events.fifo"| BIL
    OS -->|"SNS os-events.fifo"| EXE
    OS -->|"SNS os-events.fifo"| SUP
    BIL -->|"SQS os-inbound.fifo"| OS
    EXE -->|"SQS os-inbound.fifo"| OS
    SUP -->|"SQS os-inbound.fifo"| OS
    OS -->|REST| REG
    SUP -->|REST| REG
    BIL -->|REST| REG
    BIL -->|REST| OS
    EXE -->|REST| OS
    BIL <-->|"pagamento e webhook"| MP["Mercado Pago"]
    BIL -->|avisos| WA["Evolution API (WhatsApp)"]
    classDef atual fill:#ffd54f,stroke:#e65100,stroke-width:3px,color:#000
    class SUP atual
```

## Eventos deste serviço

```mermaid
flowchart LR
    T["SNS os-events.fifo"] -->|"ReservaPecasSolicitada, OSFinalizada, OSCancelada, OsTransitioned"| Q["SQS supplies-os-events.fifo"]
    Q --> SUP["Supplies"]
    SUP -->|ReservaPecasRecusada| IN["SQS os-inbound.fifo (OS)"]
    SUP -->|"POST /internal/pecas/batch"| REG["Registry"]
```

Cada evento é registrado em `processed_events` na mesma transação do estoque; a saída passa pelo outbox. Mensagem inválida vai direto à DLQ; falha de processamento volta à fila até a redrive policy levá-la à DLQ.

## Saga coreografada

**Escolha:** Saga coreografada por eventos, sem orquestrador central (RN-049, ADR-010).

**Justificativa:** os serviços ficam menos acoplados, não há um orquestrador que seja ponto único de falha e a solução reaproveita o que a OS e a Execução já usavam (outbox transacional e consumidor idempotente por `eventId`). O custo é que o fluxo fica distribuído e precisa ser rastreado pelos eventos, o que é compensado com `X-Correlation-Id` e `traceparent` propagados nas mensagens.

| Passo | Eventos | Se falhar ou for desfeito | Quem compensa |
|---|---|---|---|
| 1. Abertura da OS | `OrdemDeServicoCriada` (OS) | `OSCancelada` | Execution tira a OS da fila |
| 2. Diagnóstico e orçamento | `DiagnosticoFinalizado` (OS), `OrcamentoGerado` (Billing) | `OrcamentoReprovado` ou `OrcamentoExpirado` (72 h) | OS cancela a OS (no adendo, só descarta os itens pendentes) |
| 3. Aprovação e reserva de peças | `OrcamentoAprovado` (Billing), `ReservaPecasSolicitada` (OS) | `ReservaPecasRecusada` (Supplies): peça inexistente ou inativa | OS volta a aguardar aprovação e publica `RefazerOrcamentoSolicitado`; Billing refaz o orçamento; Execution tira a OS da fila |
| 4. Finalização e cobrança | `ExecucaoFinalizada` (Execution), `OSFinalizada` (OS) | `CobrancaFalhou` (Billing) | OS volta ao status anterior; Supplies desfaz a baixa; Execution reabre o reparo |
| 5. Pagamento e entrega | `PagamentoConfirmado` (Billing) | `PagamentoEstornado` | OS bloqueia a entrega |
| Cancelamento da OS | `OSCancelada` (OS) | etapa terminal | Supplies libera e devolve peças; Billing cancela a cobrança ou estorna; Execution encerra |

**O que este serviço compensa:** se a peça não existe ou está inativa, recusa a reserva inteira (`ReservaPecasRecusada`); com falha em um item, nada fica reservado (RN-010). Em `OSCancelada` libera o reservado e devolve o consumido. Em `OsTransitioned` de `FINALIZADA` para `EM_EXECUCAO` (falha de cobrança) desfaz a baixa e volta a reservar.

## Executar localmente

Pré-requisitos: Java 17, Docker, Node.js e o Registry no ar (`docker compose up -d --build` no [repositório do Registry](https://github.com/FIAP-SOFTWARE-ARCHITECTURE-TEAM/Mekano-Registry-Service-API)).

```bash
node scripts/ci/auth-stub.mjs "$PWD/target/certs" 9000 &   # só local: emite tokens sem conferir senha
CI_CERTS_DIR="$PWD/target/certs" docker compose -f docker-compose.yml -f docker-compose.ci.yml up -d --build   # API 8082, PostgreSQL 5434
```

Sem a chave pública montada (só `docker-compose.yml`), as rotas protegidas não aceitam tokens. O consumidor e o relay SQS vêm desligados (`SUPPLIES_SQS_CONSUMER_ENABLED`, `SUPPLIES_OUTBOX_RELAY_ENABLED`).

## API

Prefixo `/api/v4`.

| Rotas | Perfis |
|---|---|
| `/requisicoes-compra` (criar, listar, enviar, receber, cancelar) | almoxarife, administrador |
| `POST /requisicoes-compra/{uuid}/aprovar` | só administrador |
| `/nf-entrada` (registrar, consultar, cancelar com estorno) | almoxarife, administrador |
| `PUT /estoque/{pecaUuid}/minimo` | almoxarife, administrador |
| `POST /estoque/{pecaUuid}/baixas`, `POST /internal/estoque/movimentos` | só almoxarife |
| `GET /internal/estoque/**` | almoxarife, administrador, serviços |

Swagger UI em `http://localhost:8082/q/swagger-ui` e OpenAPI em `/q/openapi`, **habilitados em todos os perfis**.

No cluster, o Ingress só publica a API (não publica `/q`), então use port-forward:

```bash
kubectl -n mekano port-forward svc/mekano-supplies-service 9080:80
# http://localhost:9080/q/swagger-ui
```

Coleção Postman: [Mekano-Supplies](docs/postman/Mekano-Supplies.postman_collection.json) (variáveis passadas como no [ci.yml](.github/workflows/ci.yml)). Contratos: [docs/04-contratos-api.md](docs/04-contratos-api.md) e [docs/resources](docs/resources).

## Testes e cobertura

```bash
./mvnw -B -ntp verify   # testes com H2 e WireMock, sem Docker
```

O gate `jacoco:check` falha o build se a cobertura de linhas de qualquer módulo ficar abaixo de **80%**. Relatórios em `supplies-*/target/site/jacoco/index.html` (não há relatório agregado).

**Evidência medida com JaCoCo em 22/12/2026** (`verify` local com sucesso: 241 testes, 0 falhas, 0 erros, 0 ignorados):

| Escopo | Linhas | Instruções | Ramos |
|---|---|---|---|
| supplies-domain | **83,4%** (347/416) | 72,6% | 75,6% |
| supplies-application | **94,7%** (466/492) | 93,6% | 82,9% |
| supplies-infrastructure | **92,8%** (718/774) | 93,1% | 72,8% |
| supplies-rest | **90,2%** (259/287) | 90,7% | 55,4% |

SonarCloud: [FIAP-SOFTWARE-ARCHITECTURE-TEAM_Mekano-Supplies-Purchase-Request-Service-API](https://sonarcloud.io/summary/overall?id=FIAP-SOFTWARE-ARCHITECTURE-TEAM_Mekano-Supplies-Purchase-Request-Service-API). O plano Free só analisa a branch principal e os PRs voltados para ela, então os badges refletem essa branch e podem não incluir o que ainda está em PR.

## CI/CD e deploy

- **CI** ([ci.yml](.github/workflows/ci.yml)), em push e PR para `main`: `verify`, Compose com o Registry, Newman e SonarCloud.
- **CD** ([cd.yml](.github/workflows/cd.yml)), em push na `main` ou manual: imagem no GHCR, `terraform/app` (fila `supplies-os-events.fifo`, assinatura no SNS, IRSA) e deploy no EKS `mekano-eks`, namespace `mekano`.
- Antes: rede, cluster e `terraform/app` da OS, banco ([infra-database.yml](.github/workflows/infra-database.yml)), chave pública e segredo do serviço `supplies-purchase` no Secrets Manager, variáveis `AWS_ROLE_ARN` e `AUTH_API_URL`, secret `GHCR_PULL_TOKEN`.

> **Estado do deploy:** os workflows, o Terraform e os manifestos existem no repositório, mas o deploy da fase 4 **ainda não foi executado nem validado na AWS** (22/12/2026).

## Observabilidade

- Métricas Prometheus em `/q/metrics`; os pods têm as anotações `prometheus.io/*`.
- Logs em JSON no perfil `prod`, com `X-Correlation-Id` (recebido ou gerado) e `traceId`.
- Traces OpenTelemetry por OTLP (`OTEL_EXPORTER_OTLP_ENDPOINT`, desligue com `OTEL_SDK_DISABLED=true`); o contexto segue nas mensagens pelo atributo `traceparent`.
- Métrica própria de falha definitiva: `supplies.events.falha.definitiva`.
- Painéis, alertas e a pilha (Prometheus, Grafana, Loki, Tempo, Alloy) ficam em [Mekano-infrastructure-Observability](https://github.com/FIAP-SOFTWARE-ARCHITECTURE-TEAM/Mekano-infrastructure-Observability).

## Documentação

Índice em [docs/README.md](docs/README.md): [arquitetura](docs/01-arquitetura.md), [modelo de dados](docs/03-modelo-de-dados.md), [ADRs](docs/adr).

## Repositórios do produto

- [OS (ordem de serviço, rede e cluster)](https://github.com/FIAP-SOFTWARE-ARCHITECTURE-TEAM/Mekano-OS-Service-API)
- [Billing (orçamento e pagamento)](https://github.com/FIAP-SOFTWARE-ARCHITECTURE-TEAM/Mekano-Billing-Service-API)
- [Registry (cadastros)](https://github.com/FIAP-SOFTWARE-ARCHITECTURE-TEAM/Mekano-Registry-Service-API)
- [Execution (fila e produção)](https://github.com/FIAP-SOFTWARE-ARCHITECTURE-TEAM/Mekano-Execution-Service-API)
- [Serverless (login)](https://github.com/FIAP-SOFTWARE-ARCHITECTURE-TEAM/Mekano-Serverless)
- [Observabilidade](https://github.com/FIAP-SOFTWARE-ARCHITECTURE-TEAM/Mekano-infrastructure-Observability)
- [Documentação do produto](https://github.com/FIAP-SOFTWARE-ARCHITECTURE-TEAM/Mekano-DOCS)
