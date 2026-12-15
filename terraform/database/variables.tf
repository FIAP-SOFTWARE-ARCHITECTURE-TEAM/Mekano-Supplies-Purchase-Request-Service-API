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
  description = "Nome do microserviço dono do banco."
  type        = string
  default     = "mekano-supplies"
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
# Infraestrutura Compartilhada (mekano-shared-infra/stacks/10-network)
# -----------------------------------------------------------------------------
variable "vpc_name" {
  description = "Valor da tag Name da VPC compartilhada."
  type        = string
  default     = "mekano-vpc"
}

variable "private_subnet_tags" {
  description = "Tags usadas para localizar as subnets privadas na VPC compartilhada."
  type        = map(string)
  default = {
    "kubernetes.io/role/internal-elb" = "1"
  }
}

variable "eks_nodes_security_group_id" {
  description = "ID opcional do Security Group dos worker nodes do EKS. Se vazio, usa o CIDR da VPC."
  type        = string
  default     = ""
}

# -----------------------------------------------------------------------------
# Banco de Dados (RDS PostgreSQL exclusivo do Supplies)
# -----------------------------------------------------------------------------
variable "db_name" {
  description = "Nome do banco de dados PostgreSQL."
  type        = string
  default     = "mekano_supplies"
}

variable "db_username" {
  description = "Usuário mestre do banco PostgreSQL."
  type        = string
  default     = "mekano_supplies"
}

variable "db_instance_class" {
  description = "Classe da instância RDS."
  type        = string
  default     = "db.t4g.micro"
}

variable "db_allocated_storage" {
  description = "Armazenamento inicial do RDS em GiB."
  type        = number
  default     = 20
}

variable "db_max_allocated_storage" {
  description = "Limite máximo de autoscaling de disco do RDS em GiB. Use 0 para desabilitar."
  type        = number
  default     = 100
}

variable "db_multi_az" {
  description = "Habilita Multi-AZ no RDS."
  type        = bool
  default     = false
}

variable "db_backup_retention_period" {
  description = "Dias de retenção de backup automático do RDS. 0 desabilita no contexto acadêmico."
  type        = number
  default     = 0

  validation {
    condition     = var.db_backup_retention_period >= 0 && var.db_backup_retention_period <= 7
    error_message = "db_backup_retention_period deve estar entre 0 e 7."
  }
}

variable "db_deletion_protection" {
  description = "Proteção contra exclusão acidental do RDS. O workflow de destroy desabilita antes de destruir."
  type        = bool
  default     = true
}

variable "db_skip_final_snapshot" {
  description = "Pular snapshot final ao destruir o RDS."
  type        = bool
  default     = true
}
