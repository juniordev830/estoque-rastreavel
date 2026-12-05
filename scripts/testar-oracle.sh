#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.."

imagem=gvenzl/oracle-free:slim-faststart@sha256:cebd977833411a42170777d8e9ccf616a028a2bb137ae96498354ab6c7510268
container=""
limpar() {
  if [[ -n "$container" ]]; then
    docker rm -f --volumes "$container" >/dev/null
  fi
}
trap limpar EXIT

# Senhas novas para esta instância descartável. Não passar valores na linha de comando.
export ORACLE_PASSWORD="T4a$(openssl rand -hex 12)"
export APP_USER=estoque_it
export APP_USER_PASSWORD="E6k$(openssl rand -hex 12)"
container=$(docker run --detach --publish 127.0.0.1::1521 \
  --env ORACLE_PASSWORD --env APP_USER --env APP_USER_PASSWORD "$imagem")
unset ORACLE_PASSWORD
aguardar_oracle() {
  for ((i = 0; i < 45; i++)); do
    if docker exec "$container" healthcheck.sh >/dev/null 2>&1; then return 0; fi
    if [[ "$(docker inspect --format '{{.State.Status}}' "$container")" != running ]]; then
      printf 'Oracle Free encerrou antes de ficar pronto.\n' >&2
      return 1
    fi
    sleep 3
  done
  printf 'Oracle Free não ficou pronto dentro da janela de teste.\n' >&2
  return 1
}
aguardar_oracle

publicada=$(docker port "$container" 1521/tcp)
if [[ ! "$publicada" =~ ^127\.0\.0\.1:[1-9][0-9]*$ ]]; then
  printf 'A porta de teste precisa estar em loopback.\n' >&2
  exit 1
fi
export ESTOQUE_ORACLE_URL="jdbc:oracle:thin:@//$publicada/FREEPDB1"
export ESTOQUE_ORACLE_USUARIO="$APP_USER"
export ESTOQUE_ORACLE_SENHA="$APP_USER_PASSWORD"
unset APP_USER_PASSWORD
mvn -B -Poracle-it verify
