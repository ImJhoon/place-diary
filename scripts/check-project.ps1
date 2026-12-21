[CmdletBinding()]
param([switch]$All, [string]$Base)

$ErrorActionPreference = 'Stop'
Push-Location (Split-Path $PSScriptRoot)
try {
    $paths = @(git diff --name-only HEAD --)
    if ($LASTEXITCODE) { throw 'Cannot inspect working tree.' }
    $paths += git ls-files --others --exclude-standard
    if ($LASTEXITCODE) { throw 'Cannot inspect new files.' }
    if ($Base) {
        $paths += git diff --name-only "$Base...HEAD" --
        if ($LASTEXITCODE) { throw "Cannot compare $Base...HEAD." }
    }
    git diff --check HEAD --
    if ($LASTEXITCODE) { throw 'Working tree whitespace errors.' }
    if ($Base) {
        git diff --check "$Base...HEAD" --
        if ($LASTEXITCODE) { throw 'Branch whitespace errors.' }
    }
    & "$PSScriptRoot/check-doc-links.ps1"
    & "$PSScriptRoot/check-skills.ps1"
    if ($All -or ($paths -match '^"?(Backend/|\.editorconfig$|\.gitattributes$|\.github/workflows/backend-ci\.yml$|scripts/check-backend\.ps1$)')) {
        & "$PSScriptRoot/check-backend.ps1"
    } else {
        '[SKIP] No backend changes in selected scope.'
    }
} finally {
    Pop-Location
}
