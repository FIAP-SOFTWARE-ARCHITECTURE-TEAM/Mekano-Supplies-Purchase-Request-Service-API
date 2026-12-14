output "db_endpoint" {
  description = "Hostname do RDS do Supplies (sem porta). Use em jdbc:postgresql://<endpoint>:5432/<db_name>."
  value       = aws_db_instance.database.address
}

output "db_port" {
  description = "Porta do RDS."
  value       = aws_db_instance.database.port
}

output "db_name" {
  description = "Nome do database inicial do Supplies."
  value       = var.db_name
}

output "db_username" {
  description = "Usuário master do RDS do Supplies."
  value       = var.db_username
}

output "jdbc_url" {
  description = "URL JDBC derivada (útil para ferramentas e migração). O serviço Supplies monta a conexão a partir de SUPPLIES_DB_HOST/PORT/NAME."
  value       = "jdbc:postgresql://${aws_db_instance.database.address}:${aws_db_instance.database.port}/${var.db_name}"
}

output "db_instance_id" {
  description = "DB instance identifier usado pela AWS CLI (ex.: mekano-supplies-dev)."
  value       = aws_db_instance.database.identifier
}

output "vpc_id" {
  description = "ID da VPC compartilhada do Mekano."
  value       = data.aws_vpc.mekano.id
}

output "database_subnet_ids" {
  description = "IDs das subnets privadas do EKS usadas pelo DB subnet group do Supplies."
  value       = data.aws_subnets.private.ids
}

output "rds_security_group_id" {
  description = "ID do Security Group do RDS do Supplies."
  value       = aws_security_group.rds.id
}
