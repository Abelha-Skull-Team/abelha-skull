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

VER_NAME="1.2.0"
VER_CODE=3
APK_NAME="abelha-skull-${VER_NAME}.apk"

echo "== Abelha Skull APK v$VER_NAME =="

# ---- 0. sincroniza o jogo pra dentro dos assets do APK ----
echo "[0/7] Sincronizando jogo (index.html + assets)..."
rm -rf "$APK/assets"
mkdir -p "$APK/assets"
cp "$PROJECT/index.html" "$APK/assets/"
cp -r "$PROJECT/assets" "$APK/assets/assets"

# ---- limpa builds anteriores ----
rm -rf "$OUT"
mkdir -p "$OUT" "$DIST"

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
"$BT/aapt2" compile --dir "$APK/res" -o "$OUT/res.zip"

# ---- 4. link: manifesto + recursos + assets -> APK base ----
echo "[4/7] Montando APK base (manifesto + assets do jogo)..."
"$BT/aapt2" link \
  --manifest "$APK/AndroidManifest.xml" \
  -I "$AJAR" \
  -o "$OUT/base.apk" \
  --min-sdk-version 21 \
  --target-sdk-version 34 \
  --version-code "$VER_CODE" \
  --version-name "$VER_NAME" \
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
