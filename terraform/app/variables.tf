variable "aws_region" {
  description = "Região AWS onde a infraestrutura compartilhada está provisionada."
  type        = string
  default     = "us-east-1"
}

variable "project_name" {
  description = "Nome do projeto."
  type        = string
  default     = "mekano"
}

variable "service_name" {
  description = "Nome do microserviço."
  type        = string
  default     = "mekano-supplies-service"
}

variable "environment" {
  description = "Ambiente de implantação. Este repositório opera somente em prod."
  type        = string
  default     = "prod"

  validation {
    condition     = var.environment == "prod"
    error_message = "Este stack opera somente no ambiente prod."
  }
}

# -----------------------------------------------------------------------------
# Infraestrutura Compartilhada (EKS OIDC para IRSA)
# -----------------------------------------------------------------------------
variable "eks_cluster_name" {
  description = "Nome do cluster EKS compartilhado."
  type        = string
  default     = "mekano-eks"
}

variable "k8s_namespace" {
  description = "Namespace Kubernetes do ServiceAccount (usado na trust policy do IRSA)."
  type        = string
  default     = "mekano"
}

variable "k8s_service_account_name" {
  description = "Nome do ServiceAccount Kubernetes autorizado a assumir a role IRSA."
  type        = string
  default     = "mekano-supplies-service"
}

# -----------------------------------------------------------------------------
# Stack de banco do Supplies (state remoto para obter o secret)
# -----------------------------------------------------------------------------
variable "database_state_bucket" {
  description = "Bucket S3 do state remoto do stack terraform/database."
  type        = string
  default     = "mekano-terraform-state-us-east-1"
}

variable "database_state_key" {
  description = "Chave S3 do state remoto do stack terraform/database."
  type        = string
  default     = "services/supplies-service/prod/database/terraform.tfstate"
}

# -----------------------------------------------------------------------------
# Mensageria (SQS FIFO próprio + integração SNS/SQS com o OS Service)
# -----------------------------------------------------------------------------
variable "sqs_inbound_queue_name" {
  description = "Nome base da fila SQS FIFO de entrada do Supplies (eventos da OS)."
  type        = string
  default     = "supplies-os-events"
}

variable "sqs_max_receive_count" {
  description = "Tentativas antes de enviar mensagem para a DLQ."
  type        = number
  default     = 5
}

variable "os_events_sns_topic_name" {
  description = "Nome base do tópico SNS FIFO publicado pelo serviço de OS."
  type        = string
  default     = "os-events"
}

variable "os_inbound_sqs_queue_name" {
  description = "Nome base da fila SQS FIFO de entrada do serviço de OS."
  type        = string
  default     = "os-inbound"
}

variable "sns_filter_event_types" {
  description = "Tipos de evento filtrados na assinatura do tópico SNS os-events.fifo."
  type        = list(string)
  default     = ["ReservaPecasSolicitada", "OSFinalizada", "OSCancelada", "OsTransitioned"]
}

# -----------------------------------------------------------------------------
# Token de serviço do Registry (A3): segredo lido pelo pod via Secrets Manager
# -----------------------------------------------------------------------------
variable "registry_service_secret_arn" {
  description = "ARN opcional do secret (Secrets Manager) com o segredo de serviço usado em POST /auth/token/servico. Vazio = sem permissão extra."
  type        = string
  default     = ""
}
