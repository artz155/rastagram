# Publishes this repository as a private GitHub project.
#
# Usage (PowerShell):
#   $env:GH_TOKEN = "github_pat_..."   # token with repo administration rights
#   powershell -ExecutionPolicy Bypass -File scripts\publish-github.ps1
#
# Optional:
#   -Name rastagram      repository name
#   -Public              create a public repo instead of the default private one
#   -Description "..."
#
# The token is read from the environment only: it is never written to disk and
# never printed. GitHub has only public/private repositories; a private repo is
# reachable by you and by collaborators you invite, not by link sharing.

param(
    [string]$Name = "rastagram",
    [switch]$Public,
    [string]$Description = "AyuRust: Telegram client with a Rust MTProto core"
)

$ErrorActionPreference = "Stop"
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$token = $env:GH_TOKEN
if (-not $token) { $token = $env:GITHUB_TOKEN }
if (-not $token) {
    Write-Host "GH_TOKEN is not set. Create a fine-grained token with 'Administration' and 'Contents' write access,"
    Write-Host "then run:  `$env:GH_TOKEN='...'; .\scripts\publish-github.ps1"
    exit 1
}

$headers = @{
    Authorization          = "Bearer $token"
    Accept                 = "application/vnd.github+json"
    "User-Agent"           = "AyuRust-publisher"
    "X-GitHub-Api-Version" = "2022-11-28"
}

Push-Location $repoRoot
try {
    $status = git status --porcelain
    if ($status) {
        Write-Host "Working tree has uncommitted changes; commit them before publishing."
        exit 1
    }

    $user = Invoke-RestMethod -Uri "https://api.github.com/user" -Headers $headers
    $owner = $user.login
    Write-Host "Authenticated as $owner"

    $existing = $null
    try {
        $existing = Invoke-RestMethod -Uri "https://api.github.com/repos/$owner/$Name" -Headers $headers
    } catch {
        $existing = $null
    }

    if ($existing) {
        Write-Host "Repository $owner/$Name already exists (private=$($existing.private)); pushing into it."
    } else {
        $body = @{
            name        = $Name
            description = $Description
            private     = (-not $Public)
            has_issues  = $true
            has_wiki    = $false
        } | ConvertTo-Json
        $created = Invoke-RestMethod -Method Post -Uri "https://api.github.com/user/repos" `
            -Headers $headers -Body $body -ContentType "application/json"
        Write-Host "Created $($created.full_name) (private=$($created.private))"
    }

    $remoteUrl = "https://github.com/$owner/$Name.git"
    $remotes = @(git remote 2>&1)
    if ($remotes -contains "origin") {
        git remote remove origin 2>&1 | Out-Null
    }
    git remote add origin $remoteUrl 2>&1 | Out-Null

    # Authenticate the push without embedding the token in .git/config.
    $basic = [Convert]::ToBase64String([Text.Encoding]::ASCII.GetBytes("x-access-token:$token"))
    $env:GIT_TERMINAL_PROMPT = "0"
    git -c http.extraheader="AUTHORIZATION: basic $basic" push -u origin HEAD 2>&1 | ForEach-Object {
        Write-Host $_
    }
    if ($LASTEXITCODE -ne 0) { throw "git push failed" }
    Write-Host "Done: $remoteUrl"
} finally {
    Pop-Location
}
