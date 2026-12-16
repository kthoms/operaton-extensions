#!/usr/bin/env bash
# Renders the BPMN diagrams of the extension examples to PNG, next to each .bpmn file, with
# bpmn-to-image (https://github.com/bpmn-io/bpmn-to-image), as operaton/operaton-examples does.
#
#   tools/render-bpmn.sh                 # every example .bpmn in the repository
#   tools/render-bpmn.sh <pattern>       # only files whose path contains <pattern>
#
# Uses a local `bpmn-to-image` (npm install -g bpmn-to-image) when it is on the PATH. Otherwise it
# runs the same tool in a Docker container (Node plus the distribution's Chromium, which exists for
# amd64 and arm64), so that nothing is installed on the machine.
#
# The PNG gets the name of the BPMN file (order-process.bpmn -> order-process.png). Commit the PNG
# together with the .bpmn change; the README shows it under "Process model".
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
pattern="${1:-}"
image="${BPMN_TO_IMAGE_DOCKER_IMAGE:-node:22-bookworm-slim}"
version="${BPMN_TO_IMAGE_VERSION:-0.10.0}"

files=()
while IFS= read -r f; do
  if [ -z "$pattern" ] || [[ "$f" == *"$pattern"* ]]; then files+=("${f#"$root/"}"); fi
done < <(find "$root/plugins" "$root/connectors" "$root/clients" -path '*/example/*' -name '*.bpmn' \
  -not -path '*/target/*' -not -path '*/node_modules/*' | sort)
if [ "${#files[@]}" -eq 0 ]; then
  echo "ERROR: no example .bpmn file matches '${pattern}'" >&2
  exit 1
fi

if command -v bpmn-to-image >/dev/null 2>&1; then
  for rel in "${files[@]}"; do
    echo "  -> $rel"
    bpmn-to-image "$root/$rel:$root/${rel%.bpmn}.png"
  done
elif command -v docker >/dev/null 2>&1; then
  # Chromium refuses to run as root without --no-sandbox, and bpmn-to-image has no option for it:
  # a wrapper adds the flag. The container is throw-away and only sees the repository.
  docker run --rm -v "$root:/work" -w /work \
    -e PUPPETEER_SKIP_DOWNLOAD=true -e PUPPETEER_EXECUTABLE_PATH=/usr/local/bin/chromium-no-sandbox \
    -e BPMN_TO_IMAGE_VERSION="$version" \
    "$image" bash -c '
      set -euo pipefail
      apt-get update -qq >/dev/null
      apt-get install -y -qq --no-install-recommends chromium fonts-liberation fonts-dejavu-core >/dev/null
      printf "#!/bin/sh\nexec /usr/bin/chromium --no-sandbox \"\$@\"\n" > /usr/local/bin/chromium-no-sandbox
      chmod +x /usr/local/bin/chromium-no-sandbox
      npm install --silent --no-audit --no-fund -g "bpmn-to-image@$BPMN_TO_IMAGE_VERSION" >/dev/null 2>&1
      for rel in "$@"; do
        echo "  -> $rel"
        bpmn-to-image "/work/$rel:/work/${rel%.bpmn}.png"
      done
    ' render "${files[@]}"
else
  echo "ERROR: neither bpmn-to-image (npm install -g bpmn-to-image) nor docker is available" >&2
  exit 1
fi

for rel in "${files[@]}"; do
  [ -s "$root/${rel%.bpmn}.png" ] || { echo "ERROR: ${rel%.bpmn}.png was not written" >&2; exit 1; }
done
echo "Rendered ${#files[@]} diagram(s)."
