<#
.SYNOPSIS
  Runs one Gemini NLU evaluation CLI (a class with main) from the ai-agent-eval module.

.DESCRIPTION
  Replaces the pre-6B launch "java -Dloader.main=<class> -cp ai-agent-service/target/<boot jar> PropertiesLauncher".
  The class runs on a plain classpath: ai-agent-eval/target/classes plus the service's "classes" jar and its runtime
  dependencies (never the boot jar). The working directory is the checkinn root, as before, so relative paths such as
  ai-agent-service/.local/... and Docs/ai-agent/... resolve to the same places.

  This script reads no credential and prints no environment value. The Java process inherits the caller's environment
  exactly as the old command did: a CLI that is given --live (or another live flag) reads GEMINI_API_KEY itself.
  Run live flags only with explicit authorization; the default commands of these CLIs are offline preflights.

.EXAMPLE
  .\ai-agent-eval\run-eval.ps1 -Build GeminiEvaluationPreflight
.EXAMPLE
  .\ai-agent-eval\run-eval.ps1 com.example.aiagent.model.GeminiHybridReplay <source.json> <new-output.json>
#>
param(
    [Parameter(Mandatory = $true, Position = 0)][string]$MainClass,
    [Parameter(ValueFromRemainingArguments = $true)][string[]]$Arguments = @(),
    # Rebuild ai-agent-service + ai-agent-eval offline (tests compiled, not run) and refresh the classpath file.
    [switch]$Build
)
$ErrorActionPreference = 'Stop'

# Windows PowerShell 5.1 turns every stderr line of a native command into a terminating error under 'Stop' when
# output is redirected (Maven warnings, JVM notices). Forward stderr unchanged and let the exit code decide.
function Invoke-Native {
    $ErrorActionPreference = 'Continue'
    $exe, $rest = $args
    & $exe @rest 2>&1 | ForEach-Object {
        if ($_ -is [System.Management.Automation.ErrorRecord]) { [Console]::Error.WriteLine($_.ToString()) } else { $_ }
    }
}
$root = Split-Path -Parent $PSScriptRoot
$eval = Join-Path $root 'ai-agent-eval'
$classpathFile = Join-Path $eval 'target\eval-classpath.txt'

if ($MainClass -notmatch '^[A-Za-z_][A-Za-z0-9_]*(\.[A-Za-z_][A-Za-z0-9_]*)*$') { throw "Invalid class name: $MainClass" }
if ($MainClass -notmatch '\.') { $MainClass = "com.example.aiagent.model.$MainClass" }

Push-Location $root
try {
    if ($Build -or -not (Test-Path $classpathFile) -or -not (Test-Path (Join-Path $eval 'target\classes'))) {
        Invoke-Native mvn -o -B -ntp -q -pl ai-agent-eval -am -DskipTests package dependency:build-classpath `
            '-Dmdep.outputFile=target/eval-classpath.txt' '-DincludeScope=runtime'
        if ($LASTEXITCODE -ne 0) { throw "Maven build failed (exit $LASTEXITCODE)" }
    }
    $dependencies = (Get-Content -Raw $classpathFile).Trim()
    $classpath = (Join-Path $eval 'target\classes') + [IO.Path]::PathSeparator + $dependencies
    Invoke-Native java -cp $classpath $MainClass @Arguments
    exit $LASTEXITCODE
} finally {
    Pop-Location
}
