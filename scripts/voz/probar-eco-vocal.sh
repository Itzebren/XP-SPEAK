#!/bin/zsh
# QA de la voz de Eco Vocal: genera audios que imitan a usuarios reales (dudan, hablan bajito,
# hay ruido, no dicen nada…), los pasa por el mismo camino que el micrófono en un emulador o
# teléfono conectado y compara cada resultado con lo que debería pasar.
#
#   AZURE_SPEECH_KEY=... scripts/voz/probar-eco-vocal.sh [filtro]     (región: AZURE_SPEECH_REGION, por omisión eastus2)
#
# La llave solo se usa aquí para pedir un token de 10 minutos; a la app le llega el token.
set -e
RAIZ="${0:A:h:h:h}"
ADB="${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb"
REGION="${AZURE_SPEECH_REGION:-eastus2}"
CASOS="$RAIZ/build/eco-qa"
PAQUETE=com.xpspeak.app
: "${AZURE_SPEECH_KEY:?Falta AZURE_SPEECH_KEY}"
export JAVA_HOME="${JAVA_HOME:-/Applications/Android Studio.app/Contents/jbr/Contents/Home}"

rm -rf "$CASOS" && python3 "$RAIZ/scripts/voz/generar_casos.py" "$CASOS"
if [[ -n "$1" ]]; then
  grep -E "$1" "$CASOS/casos.tsv" > "$CASOS/filtrado.tsv" && mv "$CASOS/filtrado.tsv" "$CASOS/casos.tsv"
fi
(cd "$RAIZ" && sh ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest --console=plain -q)
"$ADB" install -r "$RAIZ/app/build/outputs/apk/debug/app-debug.apk" >/dev/null
"$ADB" install -r "$RAIZ/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk" >/dev/null
# La app no puede leer /data/local/tmp: se copia a su carpeta privada con run-as.
"$ADB" shell rm -rf /data/local/tmp/eco-qa
"$ADB" push "$CASOS" /data/local/tmp/eco-qa >/dev/null 2>&1
"$ADB" shell "run-as $PAQUETE sh -c 'rm -rf files/eco-qa && mkdir -p files && cp -r /data/local/tmp/eco-qa files/eco-qa'"

: > "$CASOS/resultados.tsv"
# De 12 en 12 casos: el token de Azure dura 10 minutos.
split -l 12 "$CASOS/casos.tsv" "$CASOS/lote."
for lote in "$CASOS"/lote.*; do
  "$ADB" push "$lote" /data/local/tmp/eco-qa/casos.tsv >/dev/null 2>&1
  "$ADB" shell "run-as $PAQUETE cp /data/local/tmp/eco-qa/casos.tsv files/eco-qa/casos.tsv"
  TOKEN="$(curl -s -m 20 -X POST "https://$REGION.api.cognitive.microsoft.com/sts/v1.0/issueToken" -H "Ocp-Apim-Subscription-Key: $AZURE_SPEECH_KEY" -H "Content-Length: 0")"
  [[ "$TOKEN" == ey* ]] || { echo "Azure no dio token: ${TOKEN[1,120]}"; exit 1 }
  "$ADB" logcat -c
  "$ADB" shell am instrument -w -e class $PAQUETE.EcoVocalAudioTest -e token "$TOKEN" -e region "$REGION" \
    $PAQUETE.test/androidx.test.runner.AndroidJUnitRunner 2>&1 | grep -E "FAILURES|Error|Exception" || true
  "$ADB" logcat -d -s ECO-QA:I | sed -n 's/.*ECO-QA *: //p' >> "$CASOS/resultados.tsv"
done
python3 "$RAIZ/scripts/voz/revisar_resultados.py" "$CASOS"
