output "rds_endpoint" {
  description = "Endpoint do RDS PostgreSQL exclusivo do Supplies."
  value       = aws_db_instance.database.address
}

output "rds_port" {
  description = "Porta do RDS PostgreSQL."
  value       = aws_db_instance.database.port
}

output "db_name" {
  description = "Nome do database inicial do Supplies."
  value       = var.db_name
}

output "db_username" {
  description = "Usuário mestre do RDS do Supplies."
  value       = var.db_username
}

output "jdbc_url" {
  description = "URL JDBC derivada para ferramentas e migração."
  value       = "jdbc:postgresql://${aws_db_instance.database.address}:${aws_db_instance.database.port}/${var.db_name}"
}

output "db_secret_name" {
  description = "Nome do Secret no Secrets Manager com as credenciais do banco."
  value       = aws_secretsmanager_secret.db.name
}

output "db_secret_arn" {
  description = "ARN do Secret no Secrets Manager com as credenciais do banco."
  value       = aws_secretsmanager_secret.db.arn
}

output "db_instance_id" {
  description = "DB instance identifier usado pela AWS CLI."
  value       = aws_db_instance.database.identifier
}

output "vpc_id" {
  description = "ID da VPC compartilhada do Mekano."
  value       = data.aws_vpc.shared.id
}

output "database_subnet_ids" {
  description = "IDs das subnets privadas usadas pelo DB subnet group do Supplies."
  value       = data.aws_subnets.private.ids
}

output "rds_security_group_id" {
  description = "ID do Security Group do RDS do Supplies."
  value       = aws_security_group.rds.id
}
