[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
$dirs = @(Get-ChildItem -Directory -LiteralPath (Join-Path (Split-Path $PSScriptRoot) '.agents/skills'))
if (!$dirs) { throw 'No project skills found.' }
foreach ($dir in $dirs) {
    $name = $dir.Name
    $body = [IO.File]::ReadAllText((Join-Path $dir.FullName 'SKILL.md'))
    $header = [regex]::Match($body, '\A---\r?\n([\s\S]+?)\r?\n---\r?\n(?=\s*\S)').Groups[1].Value
    if ($name -notmatch '^[a-z0-9-]{1,64}$' -or
        $header -cnotmatch "(?m)^name: +$name\s*$" -or
        $header -notmatch '(?m)^description: +\S' -or $body.Contains('[TODO:')) {
        throw "Invalid skill frontmatter or placeholder: $name"
    }
    $ui = [IO.File]::ReadAllText((Join-Path $dir.FullName 'agents/openai.yaml'))
    $summary = [regex]::Match($ui, '(?m)^ +short_description: +"([^"]+)"').Groups[1].Value
    if ($summary.Length -notin (25..64) -or $ui -notmatch '(?m)^ +display_name: +"\S' -or
        $ui -cnotmatch ('(?m)^ +default_prompt: +"[^\r\n"]*\$' + $name + '(?![\w-])')) {
        throw "Invalid UI metadata: $name"
    }
}
"[PASS] $($dirs.Count) project skill layouts"
