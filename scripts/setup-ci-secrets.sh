#!/usr/bin/env bash
# Sets the GitHub Actions secrets used by .github/workflows/android-ci-cd.yml
# from your local, gitignored files. Run once from the repo root:
#
#   ./scripts/setup-ci-secrets.sh                      # creates a Firebase service account with gcloud
#   ./scripts/setup-ci-secrets.sh path/to/sa-key.json  # or use a key you already downloaded
#
# Needs: gh (logged in, `gh auth login`), python3, and gcloud only if you don't pass a key file.
set -euo pipefail

REPO="moti0375/MyGlidingAssistant"
PROPS="app_local.properties"
GSJSON="app/google-services.json"
PACKAGE="com.dunihuliapps.myglidingassistant"

die() { echo "Error: $*" >&2; exit 1; }
prop() { grep -E "^$1=" "$PROPS" | head -n1 | cut -d= -f2-; }
b64() { base64 < "$1" | tr -d '\n'; }
set_secret() { printf '%s' "$2" | gh secret set "$1" --repo "$REPO" >/dev/null && echo "  ✓ $1"; }

command -v gh >/dev/null || die "GitHub CLI not found (brew install gh)"
command -v python3 >/dev/null || die "python3 not found"
gh auth status >/dev/null 2>&1 || die "run 'gh auth login' first"
[ -f "$PROPS" ] || die "$PROPS not found — run from the repo root"
[ -f "$GSJSON" ] || die "$GSJSON not found"

STORE_FILE=$(prop RELEASE_STORE_FILE)
[ -n "$STORE_FILE" ] && [ -f "$STORE_FILE" ] || die "keystore '$STORE_FILE' (RELEASE_STORE_FILE) not found"

read -r PROJECT_ID APP_ID < <(python3 - "$GSJSON" "$PACKAGE" <<'PY'
import json, sys
d = json.load(open(sys.argv[1]))
for c in d["client"]:
    if c["client_info"]["android_client_info"]["package_name"] == sys.argv[2]:
        print(d["project_info"]["project_id"], c["client_info"]["mobilesdk_app_id"]); break
else:
    sys.exit("package not found in google-services.json")
PY
)
echo "Firebase project: $PROJECT_ID   app: $APP_ID"

echo "Setting secrets on $REPO:"
set_secret GOOGLE_MAPS_API_KEY        "$(prop GOOGLE_MAPS_API_KEY)"
set_secret GOOGLE_SERVICES_JSON_BASE64 "$(b64 "$GSJSON")"
set_secret RELEASE_KEYSTORE_BASE64    "$(b64 "$STORE_FILE")"
set_secret RELEASE_STORE_PASSWORD     "$(prop RELEASE_STORE_PASSWORD)"
set_secret RELEASE_KEY_ALIAS          "$(prop RELEASE_KEY_ALIAS)"
set_secret RELEASE_KEY_PASSWORD       "$(prop RELEASE_KEY_PASSWORD)"
set_secret FIREBASE_APP_ID            "$APP_ID"

# --- Firebase service account ---
SA_KEY="${1:-}"
if [ -z "$SA_KEY" ]; then
  command -v gcloud >/dev/null || die "pass a service-account key file, or install gcloud (brew install --cask google-cloud-sdk)"
  SA="github-app-distribution@$PROJECT_ID.iam.gserviceaccount.com"
  if ! gcloud iam service-accounts describe "$SA" --project "$PROJECT_ID" >/dev/null 2>&1; then
    gcloud iam service-accounts create github-app-distribution \
      --project "$PROJECT_ID" --display-name "GitHub Actions App Distribution"
  fi
  gcloud projects add-iam-policy-binding "$PROJECT_ID" \
    --member "serviceAccount:$SA" --role roles/firebaseappdistro.admin --condition=None >/dev/null
  SA_KEY=$(mktemp)
  trap 'rm -f "$SA_KEY"' EXIT
  gcloud iam service-accounts keys create "$SA_KEY" --iam-account "$SA" --project "$PROJECT_ID"
fi
[ -f "$SA_KEY" ] || die "service-account key '$SA_KEY' not found"
set_secret FIREBASE_SERVICE_ACCOUNT_JSON "$(cat "$SA_KEY")"

echo "Done. Remember to create a tester group with alias 'testers' in Firebase App Distribution."
