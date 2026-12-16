#!/usr/bin/env bash
# ============================================================
#  Abelha Skull — publica uma build DEV de ponta a ponta
#
#  1) compila o APK  "Abelha Skull DEV"  (DEV_N)
#  2) envia a página de download ESCONDIDA + APK + version.json
#     (branch gh-pages do repo de redirecionamento, que é onde
#      fica o link secreto — não aparece no perfil nem no repo)
#  3) cria a release no repositório PRIVADO de testes (arquivo)
#
#  Uso:  DEV_N=3 bash android-apk/publish-dev.sh
#  Requer: gh autenticado, git, e o arquivo android-apk/dev-hidden.txt
# ============================================================
set -euo pipefail

APK_DIR="$(cd "$(dirname "$0")" && pwd)"
PROJECT="$(cd "$APK_DIR/.." && pwd)"

# contador da release DEV (1.2.5 DEV 1, DEV 2, ...)
if [ -z "${DEV_N:-}" ]; then
  echo "ERRO: informe o número da release DEV. Ex.: DEV_N=3 bash android-apk/publish-dev.sh" >&2
  exit 1
fi

HIDDEN_FILE="$APK_DIR/dev-hidden.txt"
if [ ! -f "$HIDDEN_FILE" ]; then
  echo "ERRO: falta $HIDDEN_FILE (endereço secreto da página de download)." >&2
  exit 1
fi
HIDDEN="$(tr -d '[:space:]' < "$HIDDEN_FILE")"
case "$HIDDEN" in
  https://*/) : ;;
  *) echo "ERRO: $HIDDEN_FILE deve conter uma URL que comece com https:// e termine com /" >&2; exit 1 ;;
esac

# versão base lida do próprio build.sh (ex.: 1.2.5)
VER_NAME="$(sed -n 's/^VER_NAME="\(.*\)"$/\1/p' "$APK_DIR/build.sh" | head -1)"
[ -n "$VER_NAME" ] || { echo "ERRO: não achei VER_NAME em build.sh" >&2; exit 1; }

TAG="${VER_NAME}.${DEV_N}"                 # 1.2.5.3  (numérico: o comparação funciona)
TITLE="${VER_NAME} DEV ${DEV_N}"           # 1.2.5 DEV 3
APK_FILE="$APK_DIR/dist/abelha-skull-${VER_NAME}-DEV${DEV_N}.apk"

NOTES="${DEV_NOTES:-Build de teste ${TITLE}. Instale pelo link escondido — o app atualiza sozinho quando sair versão nova.}"

echo "== Publicando Abelha Skull ${TITLE} =="

# ---- 1. build ----
echo "[1/3] Compilando o APK DEV..."
DEV=1 DEV_N="$DEV_N" bash "$APK_DIR/build.sh"
[ -f "$APK_FILE" ] || { echo "ERRO: APK não gerado: $APK_FILE" >&2; exit 1; }

# ---- 2. página de download escondida ----
echo "[2/3] Enviando para a página escondida..."
mkdir -p /tmp/opencode
TMP="$(mktemp -d /tmp/opencode/dev-publish.XXXXXX)"
trap 'rm -rf "$TMP"' EXIT

REPO_URL="https://x-access-token:$(gh auth token)@github.com/MoonSkulleu/abelha-skull.git"
SITE="$TMP/site"

if git ls-remote --heads "$REPO_URL" refs/heads/gh-pages | grep -q 'gh-pages$'; then
  git clone --quiet --depth 1 --branch gh-pages "$REPO_URL" "$SITE"
else
  # primeira vez: cria a branch a partir da main (o redirecionamento continua lá)
  git clone --quiet --depth 1 "$REPO_URL" "$SITE"
  git -C "$SITE" checkout --quiet -b gh-pages
fi

FOLDER="$(basename "${HIDDEN%/}")"        # nome da pasta secreta
mkdir -p "$SITE/$FOLDER"
cp "$APK_DIR/dev-page/index.html" "$SITE/$FOLDER/index.html"
cp "$APK_DIR/dev-page/logo.jpg"   "$SITE/$FOLDER/logo.jpg"
cp "$APK_FILE"                    "$SITE/$FOLDER/$(basename "$APK_FILE")"

# version.json no mesmo formato que a API do GitHub devolve
cat > "$SITE/$FOLDER/version.json" <<JSON
{
  "tag_name": "${TAG}",
  "name": "${TITLE}",
  "body": "${NOTES}",
  "assets": [
    {
      "name": "$(basename "$APK_FILE")",
      "browser_download_url": "${HIDDEN}$(basename "$APK_FILE")"
    }
  ]
}
JSON

# deixa o site fora dos buscadores e pula o Jekyll
printf 'User-agent: *\nDisallow: /\n' > "$SITE/robots.txt"
touch "$SITE/.nojekyll"

git -C "$SITE" add -A
if git -C "$SITE" diff --cached --quiet; then
  echo "      (nada novo na página escondida)"
else
  git -C "$SITE" -c user.name="MoonSkulleu" -c user.email="moon@users.noreply.github.com" \
    commit --quiet -m "Download DEV ${TITLE}"
  git -C "$SITE" push --quiet origin HEAD:gh-pages
  echo "      página atualizada"
fi

# ---- 3. release no repositório PRIVADO de testes ----
echo "[3/3] Criando a release no repositório privado de testes..."
if gh release view "$TAG" --repo MoonSkulleu/abelha-skull-testes >/dev/null 2>&1; then
  gh release upload "$TAG" "$APK_FILE" --repo MoonSkulleu/abelha-skull-testes --clobber
else
  gh release create "$TAG" "$APK_FILE" \
    --repo MoonSkulleu/abelha-skull-testes \
    --title "$TITLE" \
    --notes "$NOTES"
fi

echo
echo "== Pronto: Abelha Skull ${TITLE} =="
echo "   Link escondido (mande pra quem quiser testar):"
echo "   $HIDDEN"
echo "   Release no repo privado: https://github.com/MoonSkulleu/abelha-skull-testes/releases/tag/${TAG}"
