# Passos manuais — Mekano Supplies Database

Checklist do que precisa ser feito por uma pessoa com acesso à conta AWS e ao GitHub. O código já está no repositório.

Legenda: `[ ]` pendente · `[x]` concluído

Ordem recomendada: **1 → 2 → 3 → 4 → 5 → 6**.

---

## 1. Pré-requisitos já concluídos

- [x] Rede compartilhada provisionada pelo `mekano-shared-infra` stack `10-network`: VPC `mekano-vpc` e subnets privadas.
- [x] Bootstrap compartilhado existente: bucket `mekano-terraform-state-us-east-1`, OIDC do GitHub e role `mekano-github-actions-infra` (a trust policy já inclui este repositório).

---

## 2. Conferir credenciais locais (opcional)

```powershell
aws sts get-caller-identity --profile mekano-v4
```

Resultado esperado: conta `763500144003`.

---

## 3. Configurar variável no GitHub (repositório Supplies)

Em **Settings → Secrets and variables → Actions → Variables**:

- [ ] `AWS_ROLE_ARN` = `arn:aws:iam::763500144003:role/mekano-github-actions-infra`
- [ ] **Não** é necessário cadastrar `AWS_REGION`, `TF_STATE_BUCKET`, `VPC_NAME` ou `EKS_NODES_SECURITY_GROUP_ID` — os defaults do workflow já apontam para `us-east-1`, `mekano-terraform-state-us-east-1`, `mekano-vpc`.
- [ ] Remover secrets antigos, se existirem: `TF_VAR_DB_PASSWORD`, `AWS_TERRAFORM_ROLE_TO_ASSUME`
- [ ] **Não** cadastrar access keys da AWS

Detalhes em [VARIAVEIS.md](VARIAVEIS.md).

---

## 4. Validar o Terraform localmente (opcional)

```powershell
$env:AWS_PROFILE = "mekano-v4"
Set-Location terraform/database
terraform init -backend=false
terraform fmt -check -recursive
terraform validate
```

---

## 5. Primeiro provisionamento pelo GitHub Actions

- [ ] Garantir que o workflow `infra-database.yml` está na branch `main` (após merge do PR).
- [ ] Actions → **Infra Database (Terraform)** → Run workflow → `action=plan`.
- [ ] Revisar o plano: devem aparecer apenas recursos do Supplies (subnet group, SG, RDS, Secret).
- [ ] Executar `action=apply`.
- [ ] Confirmar via console/CLI:
  - RDS `mekano-supplies-prod-db` com status `available` e `Publicly accessible: No`;
  - Secret `mekano/prod/mekano-supplies/db` criado;
  - nova execução de `plan` sem alterações.

```powershell
aws rds describe-db-instances --profile mekano-v4 --region us-east-1 `
  --db-instance-identifier mekano-supplies-prod-db `
  --query "DBInstances[0].{Status:DBInstanceStatus,Endpoint:Endpoint.Address,Public:PubliclyAccessible}"

aws secretsmanager describe-secret --profile mekano-v4 --region us-east-1 `
  --secret-id mekano/prod/mekano-supplies/db `
  --query "{Name:Name,ARN:ARN}"
```

---

## 6. Consumo pelo microsserviço

O deploy do Supplies deverá ler o JSON do secret `mekano/prod/mekano-supplies/db` e mapear:

```text
SUPPLIES_DB_HOST=<host>
SUPPLIES_DB_PORT=<port>
SUPPLIES_DB_NAME=mekano_supplies
SUPPLIES_DB_USER=mekano_supplies
SUPPLIES_DB_PASSWORD=<password>
```

Não é necessário publicar endpoint em SSM.

---

## 7. Testar o desprovisionamento (opcional)

- [ ] Actions → **Infra Database (Terraform)** → Run workflow →
  - `action=destroy`
  - `confirm=destroy-prod`
- [ ] O workflow desabilita o `deletion_protection` do RDS e executa o `terraform destroy`.
- [ ] Confirmar remoção de RDS, SG, subnet group e secret do Supplies.
- [ ] Confirmar que VPC, bucket de state, role OIDC e o banco do Registry permanecem intactos.
