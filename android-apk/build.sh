#!/usr/bin/env bash
# ============================================================
#  Abelha Skull — build do APK universal (sem Gradle)
#  Requer: Java 21, Android SDK em ~/Android/Sdk
#  Saída:  dist/abelha-skull-1.0.0.apk
# ============================================================
set -euo pipefail

# ---- caminhos ----
PROJECT="$(cd "$(dirname "$0")/.." && pwd)"        # pasta do jogo
APK="$PROJECT/android-apk"
SDK="$HOME/Android/Sdk"
BT="$SDK/build-tools/36.0.0"
AJAR="$SDK/platforms/android-37.0/android.jar"
ECJ="$HOME/.cache/abelha-skull-build/ecj.jar"
OUT="$APK/build"
DIST="$APK/dist"

VER_NAME="1.2.5"
VER_CODE=8

# ---- modo DEV (build de teste) ----------------------------------------
#  DEV=1          -> gera a versão "Abelha Skull DEV" (pacote próprio,
#                    nome "Abelha Skull DEV", procura atualizações no
#                    repositório PRIVADO de testes)
#  DEV_N=1,2,3... -> contador da release DEV (1.2.5 DEV 1, DEV 2, ...)
#                    vira o 4º número da versão: 1.2.5.1, 1.2.5.2 ...
#  A build normal (sem DEV=1) continua idêntica à oficial.
# -----------------------------------------------------------------------
DEV="${DEV:-0}"
DEV_N="${DEV_N:-1}"
MANIFEST="$APK/AndroidManifest.xml"
RES="$APK/res"
VC="$VER_CODE"
VN="$VER_NAME"
APK_NAME="abelha-skull-${VER_NAME}.apk"
if [ "$DEV" = "1" ]; then
  DEV_VER="${VER_NAME}.${DEV_N}"          # 1.2.5.1 -> exibido como "1.2.5 DEV 1"
  DEV_VC=$((VER_CODE * 100 + DEV_N))      # versionCode próprio (801, 802, ...)
  APK_NAME="abelha-skull-${VER_NAME}-DEV${DEV_N}.apk"
  RES="$APK/res-dev"                      # ícone próprio (foto enviada pelo usuário)
  VC="$DEV_VC"
  VN="$DEV_VER"
  echo "== MODO DEV: Abelha Skull DEV v$DEV_VER (release ${VER_NAME} DEV ${DEV_N}) =="
  MANIFEST="$OUT/AndroidManifest-dev.xml"   # gerado depois da limpeza de $OUT (ver abaixo)

  # Endereço da página de download ESCONDIDA (arquivo local, não versionado).
  # É ela que serve o version.json e o APK pra quem tem o link.
  HIDDEN_FILE="$APK/dev-hidden.txt"
  if [ ! -f "$HIDDEN_FILE" ]; then
    echo "ERRO: falta o arquivo $HIDDEN_FILE" >&2
    echo "      (endereço secreto da página de download da build DEV)." >&2
    exit 1
  fi
  HIDDEN="$(tr -d '[:space:]' < "$HIDDEN_FILE")"
  case "$HIDDEN" in
    https://*/) : ;;
    *) echo "ERRO: $HIDDEN_FILE deve conter uma URL que comece com https:// e termine com /" >&2; exit 1 ;;
  esac
fi

echo "== Abelha Skull APK v$VN =="

# ---- 0. sincroniza o jogo pra dentro dos assets do APK ----
echo "[0/7] Sincronizando jogo (index.html + assets)..."
rm -rf "$APK/assets"
mkdir -p "$APK/assets"
cp "$PROJECT/index.html" "$APK/assets/"
cp -r "$PROJECT/assets" "$APK/assets/assets"

# modo DEV: a versão embutida no jogo e o updater acompanham a release DEV
# (procura na página escondida, que devolve um version.json no formato da API)
if [ "$DEV" = "1" ]; then
  sed -i \
    -e "s|const GAME_VERSION = '${VER_NAME}';|const GAME_VERSION = '${DEV_VER}';|" \
    -e "s|https://api.github.com/repos/Abelha-Skull-Team/abelha-skull/releases/latest|${HIDDEN}version.json|" \
    -e "s|https://github.com/Abelha-Skull-Team/abelha-skull/releases/latest|${HIDDEN}|" \
    "$APK/assets/index.html"
fi

# ---- limpa builds anteriores ----
rm -rf "$OUT"
mkdir -p "$OUT" "$DIST"

# ---- 0b. modo DEV: gera o manifesto variante (depois da limpeza de $OUT) ----
if [ "$DEV" = "1" ]; then
  sed -e 's|package="com.moonskull.abelhaskull"|package="com.moonskull.abelhaskull.dev"|' \
      -e 's|android:name=".MainActivity"|android:name="com.moonskull.abelhaskull.MainActivity"|' \
      -e 's|com.moonskull.abelhaskull.apkprovider|com.moonskull.abelhaskull.dev.apkprovider|' \
      -e 's|android:label="Abelha Skull"|android:label="Abelha Skull DEV"|' \
      -e "s|android:versionName=\"${VER_NAME}\"|android:versionName=\"${DEV_VER}\"|" \
      -e "s|android:versionCode=\"${VER_CODE}\"|android:versionCode=\"${DEV_VC}\"|" \
      "$APK/AndroidManifest.xml" > "$MANIFEST"
fi

# ---- repositorio de releases usado pelo updater (oficial x DEV) ----
# Oficial: slug de repo (API publica do GitHub).
# DEV: URL direta do version.json da pagina escondida.
if [ "$DEV" = "1" ]; then
  printf '%s' "${HIDDEN}version.json" > "$APK/assets/update-repo.txt"
else
  printf 'Abelha-Skull-Team/abelha-skull' > "$APK/assets/update-repo.txt"
fi

# ---- 1. compila Java -> .class ----
echo "[1/7] Compilando Java (MainActivity + ApkFileProvider)..."
java -jar "$ECJ" \
  -source 8 -target 8 \
  -classpath "$AJAR" \
  -d "$OUT/classes" \
  "$APK/src/com/moonskull/abelhaskull/"*.java

# ---- 2. .class -> classes.dex ----
echo "[2/7] Gerando classes.dex..."
"$BT/d8" \
  --release \
  --min-api 21 \
  --lib "$AJAR" \
  --output "$OUT" \
  "$OUT/classes/com/moonskull/abelhaskull/"*.class

# ---- 3. compila recursos (ícones) ----
echo "[3/7] Compilando ícones (todas as densidades)..."
"$BT/aapt2" compile --dir "$RES" -o "$OUT/res.zip"

# ---- 4. link: manifesto + recursos + assets -> APK base ----
echo "[4/7] Montando APK base (manifesto + assets do jogo)..."
"$BT/aapt2" link \
  --manifest "$MANIFEST" \
  -I "$AJAR" \
  -o "$OUT/base.apk" \
  --min-sdk-version 21 \
  --target-sdk-version 34 \
  --version-code "$VC" \
  --version-name "$VN" \
  -A "$APK/assets" \
  "$OUT/res.zip"

# ---- 5. injeta o dex no APK ----
echo "[5/7] Injetando classes.dex..."
cp "$OUT/base.apk" "$OUT/unsigned.apk"
(cd "$OUT" && zip -q -j unsigned.apk classes.dex)

# ---- 6. alinha ----
echo "[6/7] Zipalign..."
"$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

# ---- 7. gera keystore (1a vez) e assina ----
KEYSTORE="$APK/abelhaskull.keystore"
if [ ! -f "$KEYSTORE" ]; then
  echo "       Gerando keystore de assinatura..."
  keytool -genkeypair \
    -keystore "$KEYSTORE" -alias abelhaskull \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass abelhaskull2026 -keypass abelhaskull2026 \
    -dname "CN=Abelha Skull, OU=Games, O=MoonSkull, C=BR"
fi

echo "[7/7] Assinando APK..."
rm -f "$DIST/$APK_NAME"
"$BT/apksigner" sign \
  --ks "$KEYSTORE" \
  --ks-key-alias abelhaskull \
  --ks-pass pass:abelhaskull2026 \
  --key-pass pass:abelhaskull2026 \
  --out "$DIST/$APK_NAME" \
  "$OUT/aligned.apk"

"$BT/apksigner" verify --print-certs "$DIST/$APK_NAME" > /dev/null

echo ""
echo "=========================================="
echo " OK: $DIST/$APK_NAME"
ls -lh "$DIST/$APK_NAME" | awk '{print " Tamanho:", $5}'
echo "=========================================="
