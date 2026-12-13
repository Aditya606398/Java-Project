#!/usr/bin/env bash
set -euo pipefail
PROJECT_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$PROJECT_ROOT"

if ! command -v javac >/dev/null 2>&1; then
  echo "JDK compiler (javac) was not found. Install JDK 17+." >&2
  exit 1
fi

rm -rf out test-out
mkdir -p out test-out
JAVA_FILES=()
while IFS= read -r source_file; do JAVA_FILES+=("$source_file"); done < <(find matchbook -type f -name '*.java' | sort)
TEST_FILES=()
while IFS= read -r test_file; do TEST_FILES+=("$test_file"); done < <(find tests -type f -name '*.java' | sort)
if [[ ${#JAVA_FILES[@]} -eq 0 || ${#TEST_FILES[@]} -eq 0 ]]; then
  echo "Application or test sources are missing." >&2
  exit 1
fi

echo "Compiling ${#JAVA_FILES[@]} application source files..."
javac --release 17 -encoding UTF-8 -Xlint:all -Werror -cp 'lib/*' -d out "${JAVA_FILES[@]}"
echo "Compiling ${#TEST_FILES[@]} test source files..."
javac --release 17 -encoding UTF-8 -Xlint:all -Werror -cp 'out:lib/*' -d test-out "${TEST_FILES[@]}"
echo "Running regression tests..."
java -Dfile.encoding=UTF-8 -ea -cp 'out:test-out:lib/*' matchbook.tests.ProjectCoreTests
