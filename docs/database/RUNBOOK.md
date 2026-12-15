# Runbook — Mekano Supplies Database

Operação do stack `terraform/database` (RDS PostgreSQL 16 do Supplies) na conta AWS `763500144003`, região `us-east-1`.

## Pré-requisitos

- Rede compartilhada já provisionada pelo `mekano-shared-infra` stack `10-network`: VPC `mekano-vpc` com subnets privadas tagueadas com `kubernetes.io/role/internal-elb=1`.
- Bootstrap compartilhado existente: bucket `mekano-terraform-state-us-east-1`, OIDC do GitHub e role `mekano-github-actions-infra`.
- Variable do GitHub configurada: `AWS_ROLE_ARN`.

Consulte [VARIAVEIS.md](VARIAVEIS.md) para o mapa completo de variáveis e segredos.

## Workflow

Arquivo: `.github/workflows/infra-database.yml`

| Input | Valores | Uso |
|---|---|---|
| `action` | `plan`, `apply`, `destroy` | Operação Terraform |
| `confirm` | `destroy-prod` | Obrigatório somente para `destroy` |

Características:

- Execução manual via `workflow_dispatch`.
- Autenticação sem chaves estáticas via OIDC (`vars.AWS_ROLE_ARN`).
- Ambiente fixo `prod`; state em `services/supplies-service/prod/database/terraform.tfstate`.
- `apply` usa o `tfplan` salvo gerado na mesma execução.
- `destroy` valida `confirm=destroy-prod`, desabilita `deletion_protection` do RDS e só então destrói.
- Concorrência bloqueada por grupo `terraform-mekano-supplies-database-prod`.

## Operação local

```powershell
$env:AWS_PROFILE = "mekano-v4"
Set-Location terraform/database

# Opcional: configurações locais gitignored
Copy-Item backend.hcl.example backend.hcl
Copy-Item terraform.tfvars.example terraform.tfvars

terraform init -backend-config=backend.hcl
terraform fmt -check -recursive
terraform validate
terraform plan
```

Nunca commitar `backend.hcl` nem `terraform.tfvars`. A senha do banco **não** é variável do Terraform; é gerada pelo provider `random` e gravada no Secrets Manager.

## Consultar credenciais

```powershell
aws secretsmanager get-secret-value `
  --secret-id "mekano/prod/mekano-supplies/db" `
  --profile mekano-v4 `
  --region us-east-1 `
  --query SecretString --output text
```

O JSON contém `username`, `password`, `dbname`, `host`, `port` e `jdbc_url`. O deploy da aplicação deve ler diretamente o secret via AWS, mapeando para `SUPPLIES_DB_HOST/PORT/NAME/USER/PASSWORD`, sem copiar a senha para o GitHub.

## Provisionar

1. Confirmar que a VPC compartilhada existe.
2. Executar o workflow com `action=plan` e revisar.
3. Executar com `action=apply`.
4. Validar o RDS e o secret; executar `plan` novamente para confirmar ausência de drift.

## Destruir

1. Executar o workflow com `action=destroy` e `confirm=destroy-prod`.
2. O workflow aplica `db_deletion_protection=false` no RDS e depois executa `terraform destroy`.
3. São removidos apenas recursos do Supplies: RDS, Security Group, DB subnet group e Secrets Manager secret.
4. VPC compartilhada, bucket de state, role OIDC e bancos de outros serviços não são afetados.

## Troubleshooting

| Sintoma | Causa provável | Ação |
|---|---|---|
| `data.aws_vpc.shared` sem resultados | VPC não existe ou filtro `vpc_name` divergente | Conferir VPC `mekano-vpc` na conta/região e não definir `VPC_NAME` com valor incorreto |
| `data.aws_subnets.private` vazio | Subnets privadas sem tag `kubernetes.io/role/internal-elb=1` | Conferir tags da stack `10-network` |
| Erro de backend/access denied | Bucket/role/região incorretos ou `AWS_ROLE_ARN` ausente | Conferir variable do GitHub e trust da role |
| Destroy falha por deletion protection | Proteção ativa | Usar o workflow; ele desabilita antes de destruir |
| Secret com nome já existente após destroy | `recovery_window_in_days` maior que 0 | Neste stack está `0`; se alterado, purgar/aguardar antes de recriar |
