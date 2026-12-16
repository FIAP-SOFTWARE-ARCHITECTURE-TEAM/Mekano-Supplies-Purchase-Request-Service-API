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
