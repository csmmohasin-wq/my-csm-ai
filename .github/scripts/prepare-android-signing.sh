#!/usr/bin/env bash
set -euo pipefail

: "${FIREBASE_PROJECT_ID:?FIREBASE_PROJECT_ID is required}"
: "${FIREBASE_APP_ID:?FIREBASE_APP_ID is required}"
: "${RUNNER_TEMP:?RUNNER_TEMP is required}"
: "${GITHUB_ENV:?GITHUB_ENV is required}"

secret_name="csm-ai-android-signing"
bundle_file="$RUNNER_TEMP/android-signing-bundle.json"
keystore_file="$RUNNER_TEMP/csm-ai-signing.jks"
umask 077
trap 'rm -f "$bundle_file"' EXIT

create_bundle() {
  local store_password key_password key_alias
  store_password="$(openssl rand -hex 32)"
  key_password="$(openssl rand -hex 32)"
  key_alias="csm-ai-chat"

  keytool -genkeypair -noprompt \
    -keystore "$keystore_file" \
    -storepass "$store_password" \
    -keypass "$key_password" \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -alias "$key_alias" \
    -dname "CN=CSM AI Chat, OU=Android, O=CSM AI, L=Dhaka, ST=Dhaka, C=BD"

  export ANDROID_KEYSTORE_BASE64
  ANDROID_KEYSTORE_BASE64="$(base64 --wrap=0 "$keystore_file")"
  export ANDROID_KEYSTORE_PASSWORD="$store_password"
  export ANDROID_KEY_PASSWORD="$key_password"
  export ANDROID_KEY_ALIAS="$key_alias"
  python3 - "$bundle_file" <<'PY'
import json
import os
import sys

bundle = {
    "keystoreBase64": os.environ["ANDROID_KEYSTORE_BASE64"],
    "keystorePassword": os.environ["ANDROID_KEYSTORE_PASSWORD"],
    "keyAlias": os.environ["ANDROID_KEY_ALIAS"],
    "keyPassword": os.environ["ANDROID_KEY_PASSWORD"],
}
with open(sys.argv[1], "w", encoding="utf-8") as output:
    json.dump(bundle, output)
PY
}

if gcloud secrets describe "$secret_name" --project="$FIREBASE_PROJECT_ID" >/dev/null 2>&1; then
  versions="$(gcloud secrets versions list "$secret_name" \
    --project="$FIREBASE_PROJECT_ID" --format="value(name)")"
  if [[ -n "$versions" ]]; then
    gcloud secrets versions access latest --secret="$secret_name" \
      --project="$FIREBASE_PROJECT_ID" --out-file="$bundle_file"
  else
    create_bundle
    gcloud secrets versions add "$secret_name" \
      --project="$FIREBASE_PROJECT_ID" --data-file="$bundle_file"
  fi
else
  create_bundle
  gcloud secrets create "$secret_name" \
    --project="$FIREBASE_PROJECT_ID" --replication-policy=automatic
  gcloud secrets versions add "$secret_name" \
    --project="$FIREBASE_PROJECT_ID" --data-file="$bundle_file"
fi

python3 - "$bundle_file" "$keystore_file" "$GITHUB_ENV" <<'PY'
import base64
import json
import pathlib
import sys

bundle_path, keystore_path, github_env_path = sys.argv[1:]
with open(bundle_path, encoding="utf-8") as source:
    bundle = json.load(source)

fields = {
    "ANDROID_KEYSTORE_PASSWORD": bundle.get("keystorePassword"),
    "ANDROID_KEY_ALIAS": bundle.get("keyAlias"),
    "ANDROID_KEY_PASSWORD": bundle.get("keyPassword"),
}
for name, value in fields.items():
    if not isinstance(value, str) or not value or "\n" in value or "\r" in value:
        raise SystemExit(f"Signing bundle has an invalid {name} value.")

keystore = bundle.get("keystoreBase64")
if not isinstance(keystore, str) or not keystore:
    raise SystemExit("Signing bundle has no keystore data.")
pathlib.Path(keystore_path).write_bytes(base64.b64decode(keystore, validate=True))

with open(github_env_path, "a", encoding="utf-8") as output:
    output.write(f"ANDROID_KEYSTORE_PATH={keystore_path}\n")
    for name, value in fields.items():
        output.write(f"{name}={value}\n")
        print(f"::add-mask::{value}")
PY

store_password="$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["keystorePassword"])' "$bundle_file")"
key_alias="$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["keyAlias"])' "$bundle_file")"
sha1="$(keytool -list -v -keystore "$keystore_file" \
  -storepass "$store_password" -alias "$key_alias" 2>/dev/null \
  | awk '/SHA1:/ { sub(/^.*SHA1:[[:space:]]*/, ""); print; exit }' \
  | tr -d '[:space:]')"
if [[ ! "$sha1" =~ ^([[:xdigit:]]{2}:){19}[[:xdigit:]]{2}$ ]]; then
  echo "Could not determine the signing key SHA-1 fingerprint." >&2
  exit 1
fi

sha_list="$(firebase apps:android:sha:list "$FIREBASE_APP_ID" \
  --project "$FIREBASE_PROJECT_ID" --non-interactive 2>&1)"
if ! grep -Fqi "$sha1" <<< "$sha_list"; then
  firebase apps:android:sha:create "$FIREBASE_APP_ID" "$sha1" \
    --project "$FIREBASE_PROJECT_ID" --non-interactive
fi
