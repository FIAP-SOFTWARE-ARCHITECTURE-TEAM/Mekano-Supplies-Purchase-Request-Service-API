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

# O Supplies não publica nem consome eventos: a única permissão AWS de runtime
# necessária nesta etapa é ler as credenciais do próprio banco.
data "aws_iam_policy_document" "supplies_db_secret" {
  statement {
    sid       = "AllowReadSuppliesDbSecret"
    effect    = "Allow"
    actions   = ["secretsmanager:GetSecretValue"]
    resources = [data.terraform_remote_state.database.outputs.db_secret_arn]
  }
}

resource "aws_iam_role_policy" "supplies_db_secret" {
  name   = "${local.name_prefix}-db-secret-policy"
  role   = aws_iam_role.supplies_service.id
  policy = data.aws_iam_policy_document.supplies_db_secret.json
}
