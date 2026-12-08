#!/usr/bin/env bash
# Escáner de secretos (sin dependencias). Falla (exit 1) si encuentra algo. Úselo en CI y como pre-commit.
# Imprime archivo:línea:tipo; NUNCA el valor. Complementar con gitleaks/trufflehog en CI (ISO/IEC 27001:2022 A.8.4, A.8.24).
set -u
ROOT="${1:-.}"; rc=0
check() { # $1=tipo $2=regex
  while IFS=: read -r f l _; do echo "$f:$l:$1"; rc=1; done < <(grep -rInE --binary-files=without-match \
    --exclude-dir={.git,node_modules,build,.gradle,target,__MACOSX} --exclude={*.xsd,*.lock,*.p12,*.jks,secret-scan.sh,*.md} "$2" "$ROOT" 2>/dev/null)
}
check "clave-privada"       '-----BEGIN [A-Z ]*PRIVATE KEY-----'
check "openai/anthropic"    '(sk-[A-Za-z0-9_-]{20,}|sk-ant-[A-Za-z0-9_-]{20,})'
check "resend"              're_[A-Za-z0-9]{20,}'
check "stripe"              '(sk|rk)_(live|test)_[A-Za-z0-9]{16,}'
check "aws"                 'AKIA[0-9A-Z]{16}'
check "asignacion-secreta"  '(PASSWORD|SECRET|API_KEY|TOKEN|PRIVATE_KEY)[A-Z_]*[[:space:]]*[:=][[:space:]]*["'\'']?[A-Za-z0-9/+_=.-]{20,}["'\'']?[[:space:]]*$'
# Archivos de entorno versionables solo si son ejemplos
while IFS= read -r f; do case "$f" in *.example|*.sample|*.template) ;; *) echo "$f:0:archivo-env"; rc=1;; esac; done < <(find "$ROOT" -type f \( -name '.env' -o -name '.env.*' \) -not -path '*/.git/*' -not -path '*/node_modules/*' 2>/dev/null)
[ $rc -eq 0 ] && echo "secret-scan: sin hallazgos" || echo "secret-scan: HALLAZGOS (ver arriba; rote y retire los secretos)"
exit $rc
