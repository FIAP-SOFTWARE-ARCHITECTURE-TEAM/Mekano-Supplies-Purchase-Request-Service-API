# Cluster EKS compartilhado (apenas para obter o OIDC issuer do IRSA).
data "aws_eks_cluster" "shared" {
  name = var.eks_cluster_name
}

data "aws_iam_openid_connect_provider" "eks" {
  url = data.aws_eks_cluster.shared.identity[0].oidc[0].issuer
}

# State do banco do Supplies, usado apenas para obter o ARN do secret.
data "terraform_remote_state" "database" {
  backend = "s3"

  config = {
    bucket = var.database_state_bucket
    key    = var.database_state_key
    region = var.aws_region
  }
}
