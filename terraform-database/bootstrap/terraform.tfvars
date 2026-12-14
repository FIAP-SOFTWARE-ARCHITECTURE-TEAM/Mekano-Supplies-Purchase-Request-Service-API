# Copie para terraform.tfvars (gitignored) antes do apply do bootstrap.
aws_region        = "us-east-1"
state_bucket_name = "mekano-supplies-tfstate"
lock_table_name   = "mekano-supplies-tflock"

# OBRIGATORIO: valor real da claim 'sub' do repositorio (veja docs/PASSOS-MANUAIS.md).
# Formato: repo:<owner_id>@<owner>/<repo_id>@<repo>:ref:refs/heads/main
# github_oidc_subject = "repo:<owner_id>@<owner>/<repo_id>@<repo>:ref:refs/heads/main"
