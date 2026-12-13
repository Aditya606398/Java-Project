$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot

# Use UTF-8 for source compilation and rupee-symbol output in PowerShell/VS Code.
try { chcp.com 65001 | Out-Null } catch { }
$utf8 = [System.Text.UTF8Encoding]::new($false)
[Console]::OutputEncoding = $utf8
[Console]::InputEncoding = $utf8
$OutputEncoding = $utf8

if (-not (Get-Command javac -ErrorAction SilentlyContinue)) {
    throw "JDK compiler (javac) was not found. Install JDK 17+ and restart VS Code."
}
if (-not (Test-Path ".\lib\mysql-connector-j-26.10.0.jar")) {
    throw "MySQL Connector/J is missing from .\lib. Re-extract the full project ZIP."
}

if (Test-Path ".\out") { Remove-Item ".\out" -Recurse -Force }
New-Item -ItemType Directory -Force ".\out" | Out-Null
$javaFiles = @(Get-ChildItem ".\matchbook" -Recurse -Filter "*.java" | ForEach-Object { $_.FullName })
if ($javaFiles.Count -eq 0) { throw "No Java source files were found under .\matchbook." }

Write-Host "Compiling $($javaFiles.Count) Java source files..." -ForegroundColor Cyan
& javac --release 17 -encoding UTF-8 -Xlint:all -Werror -cp ".\lib\*" -d ".\out" @javaFiles
if ($LASTEXITCODE -ne 0) { throw "Compilation failed. Fix the compiler errors before running MatchBook." }

Write-Host "Compilation successful. Starting MatchBook..." -ForegroundColor Green
& java '-Dfile.encoding=UTF-8' -cp ".\out;.\lib\*" matchbook.Main
exit $LASTEXITCODE
