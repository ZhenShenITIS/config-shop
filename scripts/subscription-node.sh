#!/usr/bin/env bash
# Executed by su on the subscription node. Keep stdout for the runner handshake.
set -euo pipefail
exec 3>&1 1>&2
cd -- "${1:?Missing SUBPAGE_DIR}"
revision="${2:?Missing revision}"
run_number="${3:?Missing run number}"
service=remnawave-subscription-page
image=crump-subpage:local
release=.crump-subpage-release

if [[ -f "$release" ]] && read -r previous _ < "$release" && (( previous > run_number )); then
  echo "Skipping an older deployment of Subscription Page."
  echo SKIPPED >&3
  exit 0
fi
current="$(docker compose config --images "$service" </dev/null)"
override=
if [[ "$current" != "$image" ]]; then
  case "${current#docker.io/}" in
    remnawave/subscription-page:*|remnawave/subscription-page@*|remnawave/subscription-page) ;;
    *) echo "Unexpected image for $service in $PWD. Check the Compose project." >&2; exit 1 ;;
  esac
  # Only bootstrap a running, standard project. Preserve all existing overrides.
  if [[ -z "$(docker compose ps -q "$service" </dev/null)" ]]; then
    echo "No running $service in $PWD. Check SUBPAGE_DIR." >&2
    exit 1
  fi
  for base in compose.yaml compose.yml docker-compose.yaml docker-compose.yml; do
    if [[ -f "$base" ]]; then
      override="${base%.*}.override.${base##*.}"
      break
    fi
  done
  if [[ -z "$override" ]] || compgen -G '*compose.override.y*ml' >/dev/null; then
    echo "Check the existing Compose files in $PWD. Expected $image." >&2
    exit 1
  fi
fi

echo READY >&3
docker image load
if [[ "$(docker image inspect -f '{{index .Config.Labels "org.opencontainers.image.revision"}}' "$image")" != "$revision" ]]; then
  echo "Loaded image does not match the requested revision." >&2
  exit 1
fi
if [[ -n "$override" ]]; then
  candidate="$(mktemp .crump-override.XXXXXXXX)"
  trap 'rm -- "$candidate"' EXIT
  printf '%s\n' "${4:?Missing Compose override}" > "$candidate"
  # A hard link makes publication atomic and fails if a file already exists.
  ln -- "$candidate" "$override"
  if ! effective="$(docker compose config --images "$service")" || [[ "$effective" != "$image" ]]; then
    rm -- "$override"
    echo "Compose did not apply $override. Check COMPOSE_FILE and SUBPAGE_DIR." >&2
    exit 1
  fi
  echo "Installed $override for $service."
fi
docker compose up --detach --no-deps --no-build --pull never --wait --wait-timeout 90 "$service"
docker compose ps "$service"
printf '%s %s\n' "$run_number" "$revision" > "$release"
echo "Deployed subscription $revision."
