param(
    [Parameter(Mandatory = $true)]
    [ValidatePattern('^[a-z0-9][a-z0-9-]{1,40}$')]
    [string]$Name,
    [string]$Base = "HEAD"
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$worktreeRoot = Join-Path (Split-Path -Parent $root) "AyuRust-worktrees"
$destination = Join-Path $worktreeRoot $Name
$branch = "agent/$Name"

if (Test-Path -LiteralPath $destination) {
    throw "Worktree already exists: $destination"
}
New-Item -ItemType Directory -Force -Path $worktreeRoot | Out-Null
git -C $root worktree add -b $branch $destination $Base
if ($LASTEXITCODE -ne 0) { throw "git worktree add failed" }

Write-Host "Worktree: $destination"
Write-Host "Branch:   $branch"
Write-Host "Set GRADLE_USER_HOME=C:\AyuRust\.gradle-home and use targeted tasks."
Write-Host "Do not edit shared files from two worktrees; see docs/AGENT_WORKFLOW.md."
