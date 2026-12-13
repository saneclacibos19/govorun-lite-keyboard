#!/usr/bin/env bash
# Downloads GigaAM v4 ONNX model files into app/src/main/assets/models/gigaam-v4/.
# Total ~248 MB, gitignored — too large for regular git but served via GitHub Release.
# Files are verified by SHA-256 so a truncated or tampered download fails loud.
set -euo pipefail

RELEASE_TAG="model-gigaam-v4-rnnt-int8-pc-r3"
BASE_URL="${GOVORUN_MODEL_BASE_URL:-https://github.com/amidexe/govorun-lite/releases/download/${RELEASE_TAG}}"
# The model release has been withdrawn once already (404), so the fallback takes the same pinned files
# from the published APK of the release this code base matches and verifies the very same hashes.
FALLBACK_APK_URL="${GOVORUN_MODEL_APK_URL:-https://github.com/amidexe/govorun-lite/releases/download/v2.2.29/Govorun-Android-2.2.29.apk}"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
DEST_DIR="${SCRIPT_DIR}/../app/src/main/assets/models/gigaam-v4"
STOCK_DECODER_SHA="db691eda65d762e8aeab25b58ccbc6d23d535ff584823b25b8de59d4441df26c"
DECODER_SHA="$STOCK_DECODER_SHA"
if [[ "${1:-}" == --desktop ]]; then
  DECODER_SHA="e92cd311b5a941d2f2e7cc1864548faa8318dc4d87613c262cedb5094afaad4b"
fi

mkdir -p "${DEST_DIR}"

# Pinned package hashes. Only the decoder is patched after download.
FILES=(
  "encoder.int8.onnx|1af20471da2556a18af2438b0729c62a020475f72b2f4fce5e01b6fc8f4357c3"
  "decoder.onnx|${DECODER_SHA}"
  "tokens.txt|612c6364586d5f263bff74576767e4282729f1bc7ff89d112ac2300cead6f0d9"
)

check_hash() {
  local file="$1" expected="$2"
  local actual
  actual="$(sha256_file "${file}")"
  [[ "${actual}" == "${expected}" ]]
}

sha256_file() {
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$1" | awk '{print $1}'
  else
    shasum -a 256 "$1" | awk '{print $1}'
  fi
}

fallback_apk=""
cleanup() {
  [[ -z "${fallback_apk:-}" ]] || rm -f -- "${fallback_apk}"
}
trap cleanup EXIT

# Downloads one pinned file, or takes it from the published APK when the model release is gone.
fetch_file() {
  local filename="$1" output="$2"
  if curl --fail --location --proto '=https' --tlsv1.2 --silent --show-error \
    --output "$output" "$BASE_URL/$filename" 2>/dev/null; then
    return 0
  fi
  if [[ -z "${fallback_apk}" ]]; then
    fallback_apk="$(mktemp "${DEST_DIR}/.fallback.XXXXXX.apk")"
    echo "Fetch  installed release APK (model release is unavailable)" >&2
    curl --fail --location --proto '=https' --tlsv1.2 --silent --show-error \
      --output "${fallback_apk}" "${FALLBACK_APK_URL}"
  fi
  python3 - "${fallback_apk}" "${filename}" "${output}" <<'PY'
import shutil, sys, zipfile
apk, name, out = sys.argv[1], sys.argv[2], sys.argv[3]
with zipfile.ZipFile(apk) as bundle, bundle.open("assets/models/gigaam-v4/" + name) as src:
    with open(out, "wb") as dst:
        shutil.copyfileobj(src, dst)
PY
}

# The delta adds +4 to blank in the last two encoder frames before any token.
# Keep the upstream release immutable and verify the input and output separately.
patch_decoder() (
  local file="$1" work
  work="$(mktemp -d "${DEST_DIR}/.decoder.XXXXXX")"
  trap 'rm -rf -- "$work"' EXIT
  cp -- "$file" "$work/decoder.onnx"
  git -C "$work" init --quiet --template=""
  git -C "$work" -c apply.whitespace=nowarn apply "$SCRIPT_DIR/gigaam-v4-blank-tail.patch"
  mv -f -- "$work/decoder.onnx" "$file"
)

for entry in "${FILES[@]}"; do
  filename="${entry%%|*}"
  expected="${entry#*|}"
  dest="${DEST_DIR}/${filename}"

  if [[ -f "${dest}" ]] && check_hash "${dest}" "${expected}"; then
    echo "OK     ${filename}"
    continue
  fi

  temporary="$(mktemp "${DEST_DIR}/.${filename}.download.XXXXXX")"
  trap '[[ -z "${temporary:-}" ]] || rm -f -- "${temporary}"' EXIT
  if [[ "$filename" == decoder.onnx && -f "$dest" ]] && check_hash "$dest" "$STOCK_DECODER_SHA"; then
    cp -- "$dest" "$temporary"
  else
    echo "Fetch  ${filename}"
    if command -v gh >/dev/null && [[ -z "${GOVORUN_MODEL_BASE_URL:-}" ]] &&
      gh release download "$RELEASE_TAG" --pattern "$filename" --output - > "$temporary" 2>/dev/null; then
      :
    else
      fetch_file "$filename" "$temporary"
    fi
  fi
  if [[ "$filename" == decoder.onnx && "$expected" != "$STOCK_DECODER_SHA" ]] && check_hash "$temporary" "$STOCK_DECODER_SHA"; then
    patch_decoder "$temporary"
  fi

  if ! check_hash "${temporary}" "${expected}"; then
    actual="$(sha256_file "${temporary}")"
    echo "SHA-256 mismatch for ${filename}" >&2
    echo "  expected ${expected}" >&2
    echo "  got      ${actual}" >&2
    exit 1
  fi
  mv -f -- "${temporary}" "${dest}"
  temporary=""
  trap - EXIT
  echo "OK     ${filename}"
done

echo "Model ready in ${DEST_DIR}"
"$(dirname "${BASH_SOURCE[0]}")/download-runtime-assets.sh"
