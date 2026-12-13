#!/usr/bin/env bash
set -euo pipefail
PROJECT_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$PROJECT_ROOT"

if ! command -v javac >/dev/null 2>&1; then
  echo "JDK compiler (javac) was not found. Install JDK 17+." >&2
  exit 1
fi
if [[ ! -f "lib/mysql-connector-j-26.10.0.jar" ]]; then
  echo "MySQL Connector/J is missing from lib/. Re-extract the full ZIP." >&2
  exit 1
fi

rm -rf out
mkdir -p out
JAVA_FILES=()
while IFS= read -r source_file; do JAVA_FILES+=("$source_file"); done < <(find matchbook -type f -name '*.java' | sort)
if [[ ${#JAVA_FILES[@]} -eq 0 ]]; then
  echo "No Java source files found under matchbook/." >&2
  exit 1
fi

echo "Compiling ${#JAVA_FILES[@]} Java source files..."
javac --release 17 -encoding UTF-8 -Xlint:all -Werror -cp 'lib/*' -d out "${JAVA_FILES[@]}"
echo "Compilation successful. Starting MatchBook..."
exec java -Dfile.encoding=UTF-8 -cp 'out:lib/*' matchbook.Main
