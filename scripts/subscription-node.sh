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
if [[ "$(docker compose config --images "$service" </dev/null)" != "$image" ]]; then
  echo "Check the Subscription Page Compose override in $PWD. Expected $image." >&2
  exit 1
fi

echo READY >&3
docker image load
if [[ "$(docker image inspect -f '{{index .Config.Labels "org.opencontainers.image.revision"}}' "$image")" != "$revision" ]]; then
  echo "Loaded image does not match the requested revision." >&2
  exit 1
fi
docker compose up --detach --no-deps --no-build --pull never --wait --wait-timeout 90 "$service"
docker compose ps "$service"
printf '%s %s\n' "$run_number" "$revision" > "$release"
echo "Deployed subscription $revision."
