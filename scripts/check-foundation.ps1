$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot

Push-Location -LiteralPath $root
try {
    $documents = @(
        'README.md'
        'docs/pilot-brief.md'
        'docs/architecture.md'
        'docs/checkpoint.md'
    )

    foreach ($document in $documents) {
        $content = Get-Content -LiteralPath $document -Raw -Encoding utf8
        if ($content -notmatch '\A# \S') {
            throw "Missing Markdown title in $document"
        }

        $directory = Split-Path -Parent (Resolve-Path -LiteralPath $document).Path
        foreach ($link in [regex]::Matches($content, '\]\(([^\s():#]+\.md)(?:#[^\s)]+)?\)')) {
            $target = Join-Path $directory $link.Groups[1].Value
            if (!(Test-Path -LiteralPath $target -PathType Leaf)) {
                throw "Missing linked document in ${document}: $($link.Groups[1].Value)"
            }
        }
    }

    git diff --check
    if ($LASTEXITCODE -ne 0) { throw 'Unstaged Git diff check failed' }

    git diff --cached --check
    if ($LASTEXITCODE -ne 0) { throw 'Staged Git diff check failed' }

    'PASS: foundation documents, relative Markdown links and Git diff checks.'
}
finally {
    Pop-Location
}
