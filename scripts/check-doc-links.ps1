[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot
$files = @(Get-Item -LiteralPath (Join-Path $root 'AGENTS.md'))
foreach ($dir in 'docs', '.agents/skills', '.github') {
    $files += Get-ChildItem -LiteralPath (Join-Path $root $dir) -Recurse -File -Filter '*.md'
}
$count = 0
$broken = @()
$anchors = @{}
foreach ($file in $files) {
    $body = [IO.File]::ReadAllText($file.FullName)
    foreach ($m in [regex]::Matches($body, '\]\(([^)\s]+)\)')) {
        $link = $m.Groups[1].Value
        if ($link -match '^(?:[a-zA-Z][\w+.-]*:|//)') { continue }
        $count++
        $path, $fragment = $link -split '#', 2
        $target = $file.FullName
        if ($path) {
            $target = [IO.Path]::GetFullPath((Join-Path $file.DirectoryName ([uri]::UnescapeDataString($path))))
        }
        if (!$target.StartsWith($root + [IO.Path]::DirectorySeparatorChar) -or !(Test-Path -LiteralPath $target)) {
            $broken += "$($file.Name) -> $link"
        } elseif ($fragment -and $target.EndsWith('.md')) {
            if (!$anchors.ContainsKey($target)) {
                $anchors[$target] = foreach ($heading in [regex]::Matches([IO.File]::ReadAllText($target), '(?m)^#{1,6} +(.+)$')) {
                    $heading.Groups[1].Value.Trim().ToLowerInvariant() -replace '[^\p{L}\p{N}_ -]', '' -replace ' ', '-'
                }
            }
            if ([uri]::UnescapeDataString($fragment) -notin $anchors[$target]) {
                $broken += "$($file.Name) -> $link"
            }
        }
    }
}
if ($broken) { throw ($broken -join [Environment]::NewLine) }
"[PASS] $count local Markdown links"
