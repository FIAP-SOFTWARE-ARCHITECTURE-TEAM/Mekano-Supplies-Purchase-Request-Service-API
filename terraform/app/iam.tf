locals {
  name_prefix          = "${var.service_name}-${var.environment}"
  eks_oidc_issuer_host = replace(data.aws_eks_cluster.shared.identity[0].oidc[0].issuer, "https://", "")
}

data "aws_iam_policy_document" "irsa_assume_role" {
  statement {
    effect  = "Allow"
    actions = ["sts:AssumeRoleWithWebIdentity"]

    principals {
      type        = "Federated"
      identifiers = [data.aws_iam_openid_connect_provider.eks.arn]
    }

    condition {
      test     = "StringEquals"
      variable = "${local.eks_oidc_issuer_host}:aud"
      values   = ["sts.amazonaws.com"]
    }

    condition {
      test     = "StringEquals"
      variable = "${local.eks_oidc_issuer_host}:sub"
      values   = ["system:serviceaccount:${var.k8s_namespace}:${var.k8s_service_account_name}"]
    }
  }
}

resource "aws_iam_role" "supplies_service" {
  name               = "${local.name_prefix}-irsa-role"
  assume_role_policy = data.aws_iam_policy_document.irsa_assume_role.json

  tags = {
    Name = "${local.name_prefix}-irsa-role"
  }
}

data "aws_iam_policy_document" "supplies_db_secret" {
  statement {
    sid       = "AllowReadSuppliesDbSecret"
    effect    = "Allow"
    actions   = ["secretsmanager:GetSecretValue"]
    resources = [data.terraform_remote_state.database.outputs.db_secret_arn]
  }

  dynamic "statement" {
    for_each = var.registry_service_secret_arn == "" ? [] : [var.registry_service_secret_arn]
    content {
      sid       = "AllowReadRegistryServiceSecret"
      effect    = "Allow"
      actions   = ["secretsmanager:GetSecretValue"]
      resources = [statement.value]
    }
  }
}

resource "aws_iam_role_policy" "supplies_db_secret" {
  name   = "${local.name_prefix}-db-secret-policy"
  role   = aws_iam_role.supplies_service.id
  policy = data.aws_iam_policy_document.supplies_db_secret.json
}

# Saga coreografada (RN-049): consome a fila própria (e DLQ) e publica na fila de entrada da OS.
data "aws_iam_policy_document" "supplies_messaging" {
  statement {
    sid    = "AllowConsumeSuppliesOsEventsQueue"
    effect = "Allow"
    actions = [
      "sqs:ReceiveMessage",
      "sqs:DeleteMessage",
      "sqs:GetQueueAttributes",
      "sqs:ChangeMessageVisibility"
    ]
    resources = [
      aws_sqs_queue.supplies_os_events.arn,
      aws_sqs_queue.supplies_os_events_dlq.arn
    ]
  }

  # SuppliesSqsConsumer.enviarADlq faz sqs:SendMessage direto na DLQ.
  statement {
    sid       = "AllowSendSuppliesDlq"
    effect    = "Allow"
    actions   = ["sqs:SendMessage"]
    resources = [aws_sqs_queue.supplies_os_events_dlq.arn]
  }

  statement {
    sid       = "AllowSendOsInboundQueue"
    effect    = "Allow"
    actions   = ["sqs:SendMessage"]
    resources = [data.aws_sqs_queue.os_inbound.arn]
  }
}

resource "aws_iam_role_policy" "supplies_messaging" {
  name   = "${local.name_prefix}-messaging-policy"
  role   = aws_iam_role.supplies_service.id
  policy = data.aws_iam_policy_document.supplies_messaging.json
}
