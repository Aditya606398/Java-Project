$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot

try { chcp.com 65001 | Out-Null } catch { }
$utf8 = [System.Text.UTF8Encoding]::new($false)
[Console]::OutputEncoding = $utf8
[Console]::InputEncoding = $utf8
$OutputEncoding = $utf8

if (-not (Get-Command javac -ErrorAction SilentlyContinue)) {
    throw "JDK compiler (javac) was not found. Install JDK 17+ and restart VS Code."
}
if (Test-Path ".\out") { Remove-Item ".\out" -Recurse -Force }
if (Test-Path ".\test-out") { Remove-Item ".\test-out" -Recurse -Force }
New-Item -ItemType Directory -Force ".\out", ".\test-out" | Out-Null

$javaFiles = @(Get-ChildItem ".\matchbook" -Recurse -Filter "*.java" | ForEach-Object { $_.FullName })
$testFiles = @(Get-ChildItem ".\tests" -Recurse -Filter "*.java" | ForEach-Object { $_.FullName })
if ($javaFiles.Count -eq 0 -or $testFiles.Count -eq 0) { throw "Application or test source files are missing." }

Write-Host "Compiling application ($($javaFiles.Count) source files)..." -ForegroundColor Cyan
& javac --release 17 -encoding UTF-8 -Xlint:all -Werror -cp ".\lib\*" -d ".\out" @javaFiles
if ($LASTEXITCODE -ne 0) { throw "Application compilation failed." }

Write-Host "Compiling regression tests ($($testFiles.Count) test files)..." -ForegroundColor Cyan
& javac --release 17 -encoding UTF-8 -Xlint:all -Werror -cp ".\out;.\lib\*" -d ".\test-out" @testFiles
if ($LASTEXITCODE -ne 0) { throw "Test compilation failed." }

Write-Host "Running regression tests..." -ForegroundColor Cyan
& java '-Dfile.encoding=UTF-8' -ea -cp ".\out;.\test-out;.\lib\*" matchbook.tests.ProjectCoreTests
if ($LASTEXITCODE -ne 0) { throw "One or more regression tests failed." }
Write-Host "All regression tests passed." -ForegroundColor Green
