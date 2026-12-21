# Terraform App — Mekano Supplies

Infraestrutura AWS da aplicação **Mekano Supplies Purchase Request Service**, independente do stack de banco.

## Recursos provisionados

- IAM Role para IRSA vinculada ao ServiceAccount Kubernetes `mekano/mekano-supplies-service`.
- Política inline de leitura (`secretsmanager:GetSecretValue`) restrita ao secret do banco do Supplies, cujo ARN é obtido do state remoto de `terraform/database`.
- Fila FIFO `supplies-os-events.fifo` + DLQ `supplies-os-events-dlq.fifo` (redrive após `sqs_max_receive_count`), policy da fila permitindo `sqs:SendMessage` do tópico SNS `os-events.fifo` e assinatura com `raw_message_delivery = true` e filtro `eventType` em `ReservaPecasSolicitada`, `OSFinalizada`, `OSCancelada`, `OsTransitioned` (`messaging.tf`).
- Política IRSA de mensageria: consumo da fila/DLQ do Supplies e `sqs:SendMessage` em `os-inbound.fifo`; leitura opcional do secret do token de serviço do Registry (`registry_service_secret_arn`).
- Tópico `os-events.fifo` e fila `os-inbound.fifo` são pré-requisitos do OS Service, descobertos por nome via `data` (sem SSM — ADR-021/CR-009).
- Outputs: `irsa_role_arn`, `k8s_namespace`, `k8s_service_account_name`, `db_secret_arn`, `supplies_os_events_queue_url`, `supplies_os_events_dlq_url` e `os_inbound_queue_url` (alimentam `SUPPLIES_INBOUND_QUEUE_URL`, `SUPPLIES_INBOUND_DLQ_URL`, `OS_INBOUND_QUEUE_URL`).

## Fora de escopo

- RDS e secret do banco (stack `terraform/database`).
- VPC, EKS, OIDC provider, NLB e API Gateway (repositório `mekano-shared-infra`).
- Deploy da aplicação e manifests Kubernetes.

## State

- Bucket: `mekano-terraform-state-us-east-1`
- Key: `services/supplies-service/prod/app/terraform.tfstate`
- Lock: `use_lockfile = true`, criptografia habilitada.

## Uso local

```powershell
$env:AWS_PROFILE = "mekano-v4"
Set-Location terraform/app

Copy-Item backend.hcl.example backend.hcl
Copy-Item terraform.tfvars.example terraform.tfvars

terraform init -backend-config=backend.hcl
terraform fmt -check -recursive
terraform validate
terraform plan
```

## Workflow

`.github/workflows/infra-app.yml` (`workflow_dispatch`) executa `plan`, `apply` ou `destroy` no ambiente `prod`.

- `destroy` exige `confirm = destroy-prod`.
- Autenticação via OIDC com `vars.AWS_ROLE_ARN`.
- Preflight valida a existência do cluster EKS compartilhado antes do Terraform.
- Variáveis opcionais: `AWS_REGION`, `TF_STATE_BUCKET`, `EKS_CLUSTER_NAME`, `K8S_NAMESPACE`, `K8S_SERVICE_ACCOUNT_NAME`.

Ordem de remoção completa: destruir `app` antes de `database`.
