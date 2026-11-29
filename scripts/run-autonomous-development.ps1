$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$roadmap = Join-Path $root 'docs/AUTONOMOUS_ROADMAP.md'
$stateDir = Join-Path $root 'tmp/ayurust-autonomy'
$journal = Join-Path $stateDir 'progress.log'
$orchestrator = 'ses_decd6cae9ffeAoINsFw0mk2143'
$worker = 'ses_df4f09383ffeKg1Z3zly1VLcW1'
$cliRoot = Join-Path $env:APPDATA 'ai.opencode.desktop/cli'
$cli = Get-ChildItem -LiteralPath $cliRoot -Recurse -Filter 'opencode-cli.exe' -ErrorAction SilentlyContinue |
    Sort-Object LastWriteTime -Descending |
    Select-Object -First 1 -ExpandProperty FullName

function Write-ProgressEntry($message) {
    $line = "$(Get-Date -Format o) $message"
    Add-Content -LiteralPath $journal -Value $line -Encoding utf8
    Write-Host $line
}

function Wait-ForSessions {
    while ($true) {
        $reply = & $cli api get /api/session/active
        if ($LASTEXITCODE -ne 0) { throw 'Failed to read OpenCode session status.' }
        $active = ($reply | ConvertFrom-Json).data
        if ($null -eq $active) { throw 'OpenCode returned no session status.' }
        if (!$active.PSObject.Properties[$orchestrator] -and !$active.PSObject.Properties[$worker]) {
            return
        }
        Start-Sleep -Seconds 15
    }
}

if (!$cli -or !(Test-Path -LiteralPath $cli -PathType Leaf)) { throw "OpenCode CLI missing under $cliRoot" }
$stages = @(Get-Content -LiteralPath $roadmap -Encoding utf8 | Where-Object { $_ -match '^\| E\d{2} \|' })
if ($stages.Count -eq 0) { throw 'No stages found in the roadmap.' }
New-Item -ItemType Directory -Path $stateDir -Force | Out-Null
$lock = [IO.File]::Open((Join-Path $stateDir 'runner.lock'), 'OpenOrCreate', 'ReadWrite', 'None')
Push-Location -LiteralPath $root
try {
    Write-ProgressEntry 'Controller started. Waiting for existing OpenCode work.'
    foreach ($row in $stages) {
        $stage = ($row -split '\|')[1].Trim()
        if (Test-Path -LiteralPath $journal) {
            $recorded = Select-String -LiteralPath $journal -Pattern " (DONE|DEFERRED) $stage$" -Quiet
            if ($recorded) { continue }
        }

        $verified = $false
        for ($attempt = 1; $attempt -le 2; $attempt++) {
            Wait-ForSessions
            $token = [guid]::NewGuid().ToString('N')
            $prompt = @"
Продолжи AyuRust. Выполни этап $stage из docs/AUTONOMOUS_ROADMAP.md.
$row
Ты оркестратор. Проверь AUDIT.md, актуальный Git diff и результаты предыдущего хода. Уже проверенные сценарии повторно не делегируй.
Исполнитель только существующая сессия DeepSeek $worker в C:\AyuRust, модель opencode-go/deepseek-v4.1-flash. Через OpenCode CLI передавай задания в неё по одному и дожидайся результатов. Перед отправкой самостоятельно проверь, что она свободна. Текущий рабочий каталог и накопленный diff сохраняй. Не используй иные сессии исполнителей. Сохрани пользовательские правки, без публикации и push. Для тестов используй отдельную тестовую среду. Генерацию картинок передавай Codex.
Если этап слишком велик для одного задания, последовательно выдай DeepSeek несколько небольших заданий. После каждого проверь diff и результаты. Критерии можно закрывать уже имеющимися доказательствами. Пока есть работа по этапу, продолжай после промежуточной сводки.
Зафиксируй проверенное и ограничения в AUDIT.md. Если все критерии закрыты, последней строкой финального ответа выведи AYURUST_STAGE $token DONE. Если весь доступный объём закрыт и остаётся внешний блокер, укажи его в AUDIT.md и выведи AYURUST_STAGE $token DEFERRED. Если осталась доступная работа, заверши её до финального ответа. Следующий этап запустит контроллер.
"@
            Write-ProgressEntry "START $stage attempt $attempt"
            $result = & $cli run --session $orchestrator -- $prompt
            $code = $LASTEXITCODE
            $plain = ($result -join "`n") -replace "$([char]27)\[[0-9;]*m", ''
            $receipt = [regex]::Match($plain.TrimEnd(), "AYURUST_STAGE $token (DONE|DEFERRED)$")
            if ($code -eq 0 -and $receipt.Success) {
                Write-ProgressEntry "$($receipt.Groups[1].Value) $stage"
                $verified = $true
                break
            }
            $reason = if ($plain -match 'usage limit reached|rate limit|provider\.[a-z-]+-limit') {
                ' (provider limit)'
            } elseif ($plain -match 'session.*busy|already running') {
                ' (session busy)'
            } else {
                ''
            }
            Write-ProgressEntry "INCOMPLETE $stage attempt $attempt (OpenCode exit $code$reason)"
        }
        if (!$verified) { throw "No verified outcome for $stage. See the OpenCode orchestrator session." }
    }
    Write-ProgressEntry 'Queue processed. Deferred criteria are listed in AUDIT.md.'
} finally {
    Pop-Location
    $lock.Dispose()
}
