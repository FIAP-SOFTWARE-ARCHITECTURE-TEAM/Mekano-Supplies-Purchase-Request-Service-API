#!/usr/bin/env bash
# Renderiza um overlay Kustomize trocando cada REPLACE_WITH_<NOME> pela variável de ambiente <NOME>.
# Falha, sem aplicar nada no cluster, se algum valor faltar. Uso: render-manifests.sh <dir> <saida.yaml>
set -euo pipefail

conteudo=$(kubectl kustomize "$1")$'\n'
faltando=()
# Nomes mais longos primeiro, para um nome não substituir o prefixo de outro.
for marcador in $(grep -o 'REPLACE_WITH_[A-Z0-9_]*' <<<"$conteudo" | sort -u | awk '{ print length, $0 }' | sort -rn | cut -d' ' -f2); do
  nome="${marcador#REPLACE_WITH_}"
  valor="${!nome:-}"
  if [ -z "${valor//[[:space:]]/}" ] || [[ "$valor" == *REPLACE_WITH_* ]]; then
    faltando+=("$nome")
    continue
  fi
  # O Kustomize tira as aspas do YAML: valor inteiro volta entre aspas, para número não virar inteiro
  conteudo="${conteudo//": $marcador"$'\n'/": \"$valor\""$'\n'}"
  conteudo="${conteudo//"$marcador"/"$valor"}"
done

if [ ${#faltando[@]} -gt 0 ]; then
  echo "::error::Deploy abortado: manifestos ficariam com placeholder." >&2
  printf 'Faltando: %s\n' "${faltando[@]}" >&2
  exit 1
fi
printf '%s\n' "$conteudo" > "$2"
