#!/data/data/com.termux/files/usr/bin/bash
# Uso: bash validar_en_actions.sh   (desde el clon, con la rama nucleo-v1.3 y el token en ~/.jarvis_token)
# Sube la rama, espera al workflow de ESE commit y baja registros y APK a ~/validacion_v13/
set -e
REPO=octavofernandez275-del/Jarvis; RAMA=nucleo-v1.3
TOKEN=$(cat ~/.jarvis_token); SHA=$(git rev-parse HEAD)
git push "https://octavofernandez275-del:${TOKEN}@github.com/${REPO}.git" "$RAMA"
API="https://api.github.com/repos/${REPO}"; H="Authorization: Bearer ${TOKEN}"
echo "Esperando el workflow del commit $SHA ..."
for i in $(seq 1 60); do
  R=$(curl -s -H "$H" "$API/actions/runs?head_sha=$SHA")
  ID=$(echo "$R" | grep -m1 '"id"' | tr -dc 0-9); ST=$(echo "$R" | grep -m1 '"conclusion"' | cut -d'"' -f4)
  [ -n "$ID" ] && [ -n "$ST" ] && break; sleep 60
done
echo "Run $ID conclusión: $ST"
mkdir -p ~/validacion_v13 && cd ~/validacion_v13
curl -sL -H "$H" "$API/actions/runs/$ID/logs" -o logs-completos.zip
curl -s -H "$H" "$API/actions/runs/$ID/artifacts" > artefactos.json
echo "Registros en ~/validacion_v13 (logs-completos.zip, artefactos.json). Conclusión: $ST"
