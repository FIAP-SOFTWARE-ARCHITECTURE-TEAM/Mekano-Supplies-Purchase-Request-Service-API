output "irsa_role_arn" {
  description = "ARN da IAM Role (IRSA) vinculada ao ServiceAccount do Supplies no EKS."
  value       = aws_iam_role.supplies_service.arn
}

output "k8s_namespace" {
  description = "Namespace Kubernetes esperado na trust policy do IRSA."
  value       = var.k8s_namespace
}

output "k8s_service_account_name" {
  description = "ServiceAccount Kubernetes autorizado a assumir a role IRSA."
  value       = var.k8s_service_account_name
}

output "db_secret_arn" {
  description = "ARN do secret do banco do Supplies ao qual a role tem acesso de leitura."
  value       = data.terraform_remote_state.database.outputs.db_secret_arn
}

output "supplies_os_events_queue_url" {
  description = "URL da fila FIFO de entrada do Supplies (SUPPLIES_INBOUND_QUEUE_URL)."
  value       = aws_sqs_queue.supplies_os_events.url
}

output "supplies_os_events_dlq_url" {
  description = "URL da DLQ do Supplies (SUPPLIES_INBOUND_DLQ_URL)."
  value       = aws_sqs_queue.supplies_os_events_dlq.url
}

output "os_inbound_queue_url" {
  description = "URL da fila os-inbound.fifo (OS_INBOUND_QUEUE_URL)."
  value       = data.aws_sqs_queue.os_inbound.url
}
