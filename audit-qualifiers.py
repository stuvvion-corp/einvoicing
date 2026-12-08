#!/usr/bin/env python3
"""
Audita src/main/kotlin en busca de inyecciones de DatabaseClient sin
@Qualifier("writeDatabaseClient") / @Qualifier("readDatabaseClient") explícito.

Uso:
    python3 audit-qualifiers.py [ruta_al_proyecto]

Sale con código 1 si encuentra algún caso (útil como paso en CI).
"""
import re
import os
import sys

ROOT = sys.argv[1] if len(sys.argv) > 1 else "src/main/kotlin"
PATTERN = re.compile(r'private val (\w+)\s*:\s*DatabaseClient')

def main():
    findings = []
    for root, _, files in os.walk(ROOT):
        for fn in files:
            if not fn.endswith(".kt"):
                continue
            path = os.path.join(root, fn)
            with open(path, encoding="utf-8") as f:
                lines = f.readlines()
            for i, line in enumerate(lines):
                m = PATTERN.search(line)
                if not m:
                    continue
                context = "".join(lines[max(0, i - 3):i]) + line
                if "@Qualifier" not in context:
                    findings.append((path, i + 1, m.group(1), line.strip()))

    if not findings:
        print("✅ Todos los DatabaseClient tienen @Qualifier explícito.")
        return 0

    print(f"❌ {len(findings)} inyección(es) de DatabaseClient SIN @Qualifier:\n")
    for path, lineno, param_name, content in findings:
        suggestion = "readDatabaseClient" if "Read" in path else "writeDatabaseClient"
        print(f"  {path}:{lineno}")
        print(f"    {content}")
        print(f"    -> agregar: @Qualifier(\"{suggestion}\")\n")
    return 1

if __name__ == "__main__":
    sys.exit(main())
