#Requires -Version 7.4
<#
.SYNOPSIS
    Check, offline, that queue-draft.ps1 puts a draft in the notes repo's people/drafts/.

.DESCRIPTION
    Runs queue-draft.ps1 with gh replaced by a stand-in that keeps each call, so nothing reaches
    GitHub. The draft must go to people/drafts/ in the notes repo, under a name the phone takes
    (PeopleDrafts.DRAFT_ID), with its text unchanged, and only after gh is found signed in as
    the owner and the repo private. With -WhatIf it must make the same checks, upload nothing,
    and say where the draft would go. A draft over the Assistant's limit, a repo that is not
    private, and another GitHub account must each stop it before anything is uploaded. The
    draft's text must never be printed: what reaches the console is read back from a
    transcript.

    It needs no GitHub access or real data, and deletes its temporary folder at the end. Exits 1
    when a check fails.

.EXAMPLE
    .\scripts\test-queue-draft.ps1
#>
$ErrorActionPreference = 'Stop'
# The names here start with "test" because queue-draft.ps1 runs in a scope below this one and
# PowerShell's names ignore case: a $owner here would be read as its -Owner.
$testQueue = Join-Path $PSScriptRoot 'queue-draft.ps1'
# Made up, so a run that somehow reached the real gh would stop at its account check.
$testOwner = 'synthetic-owner'
$testRepo = 'synthetic-notes'
$testMarker = 'synthetic-marker-4f1c'
# What the stand-in for gh answers: the account it is signed in as, and every repo's visibility.
$testAccount = $testOwner
$testVisibility = 'PRIVATE'
$testTemp = Join-Path ([IO.Path]::GetTempPath()) "queue-draft-test-$([guid]::NewGuid())"
$testCalls = [System.Collections.Generic.List[object]]::new()
$testFailures = [System.Collections.Generic.List[string]]::new()

function Check([string]$What, [bool]$Passed) {
    if ($Passed) { Write-Host "  ok    $What" -ForegroundColor Green } else { Write-Host "  FAIL  $What" -ForegroundColor Red; $testFailures.Add($What) }
}

# Stands in for the GitHub CLI: queue-draft.ps1 finds this function before gh.exe. It is signed
# in as $testAccount, calls every repository $testVisibility, accepts uploads, and keeps each
# call's arguments and piped body.
function gh {
    $testCall = [pscustomobject]@{ Arguments = @($args | ForEach-Object { "$_" }); Body = (@($input) -join "`n") }
    $testCalls.Add($testCall)
    $global:LASTEXITCODE = 0
    switch -Wildcard ($testCall.Arguments -join ' ') {
        'api user *' { return $testAccount }
        'repo view *' { return $testVisibility }
        'api -X PUT *' { return 'uploaded' }
        default { $global:LASTEXITCODE = 1 }
    }
}

# Runs queue-draft.ps1 on one draft: everything it printed, with what went straight to the
# console (as -WhatIf's line does) read back from a transcript, and the error it stopped with.
function Invoke-TestQueue([string]$TestText, [switch]$TestWhatIf) {
    $testCalls.Clear()
    $testOptions = @{ Owner = $testOwner; LifeRepo = $testRepo }
    if ($TestWhatIf) { $testOptions.WhatIf = $true }
    $testLog = Join-Path $testTemp "console-$([guid]::NewGuid()).txt"
    $testPrinted = ''
    $testError = ''
    Start-Transcript -LiteralPath $testLog -UseMinimalHeader | Out-Null
    try {
        $testPrinted = @($TestText | & $testQueue @testOptions *>&1 | ForEach-Object { "$_" }) -join "`n"
    } catch {
        $testError = $_.Exception.Message
    } finally {
        Stop-Transcript | Out-Null
    }
    [pscustomobject]@{ Printed = $testPrinted + "`n" + (Get-Content -LiteralPath $testLog -Raw); Error = $testError }
}

function Get-TestUploads { @($testCalls | Where-Object { ($_.Arguments -join ' ') -like 'api -X PUT *' }) }

# Where the first call like the pattern came among the calls to gh, or -1.
function Get-TestCallIndex([string]$TestPattern) {
    for ($testIndex = 0; $testIndex -lt $testCalls.Count; $testIndex++) {
        if (($testCalls[$testIndex].Arguments -join ' ') -like $TestPattern) { return $testIndex }
    }
    -1
}

try {
    New-Item -ItemType Directory -Path $testTemp | Out-Null

    Write-Host '==> A draft' -ForegroundColor Cyan
    $testRun = Invoke-TestQueue "On 2026-11-30 I talked with Synthetic Person ($testMarker).`r`nThey are made up for this test.  "
    Check 'queues without an error' (-not $testRun.Error)
    $testUploads = Get-TestUploads
    $testTarget = if ($testUploads.Count -eq 1) { $testUploads[0].Arguments[3] } else { '' }
    Check 'uploads one file, to people/drafts/ in the notes repo, named as the phone expects' (
        $testTarget -match "^repos/$testOwner/$testRepo/contents/people/drafts/[0-9]{8}T[0-9]{6}Z-[0-9a-f]{8}\.txt$")
    $testUser = Get-TestCallIndex 'api user *'
    $testView = Get-TestCallIndex "repo view $testOwner/$testRepo *"
    Check 'checks first that gh is the owner''s and that the notes repo is private' (
        $testUser -ge 0 -and $testView -gt $testUser -and (Get-TestCallIndex 'api -X PUT *') -gt $testView)
    Check "never asks for Network App's repository" (-not @($testCalls | Where-Object { ($_.Arguments -join ' ') -match 'network-app-data|inbox' }))
    $testBody = if ($testUploads.Count -eq 1) { $testUploads[0].Body | ConvertFrom-Json } else { $null }
    $testSent = if ($testBody) { [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($testBody.content)) } else { '' }
    Check 'uploads the text on main, trimmed and with plain line ends' (
        $testBody -and $testBody.branch -eq 'main' -and $testSent -ceq "On 2026-11-30 I talked with Synthetic Person ($testMarker).`nThey are made up for this test.")
    Check 'says where the draft went' ($testRun.Printed -match "people/drafts/[0-9]{8}T[0-9]{6}Z-[0-9a-f]{8}\.txt in $testOwner/$testRepo")
    Check 'never prints the draft' (-not $testRun.Printed.Contains($testMarker) -and -not $testRun.Error.Contains($testMarker))

    Write-Host '==> A draft with -WhatIf' -ForegroundColor Cyan
    $testDry = Invoke-TestQueue "On 2026-11-30 I talked with Synthetic Person ($testMarker)." -TestWhatIf
    Check 'goes without an error' (-not $testDry.Error)
    Check 'makes the same checks' ((Get-TestCallIndex 'api user *') -ge 0 -and (Get-TestCallIndex "repo view $testOwner/$testRepo *") -ge 0)
    Check 'uploads nothing, and does not say it queued' ((Get-TestUploads).Count -eq 0 -and -not $testDry.Printed.Contains('Queued a'))
    Check 'says where the draft would go' (
        $testDry.Printed -match "Queue a \d+-character draft.+people/drafts/[0-9]{8}T[0-9]{6}Z-[0-9a-f]{8}\.txt in $testOwner/$testRepo")
    Check 'never prints it' (-not $testDry.Printed.Contains($testMarker) -and -not $testDry.Error.Contains($testMarker))

    Write-Host '==> A draft over the limit' -ForegroundColor Cyan
    $testLong = Invoke-TestQueue ("$testMarker " + ('x' * 4000))
    Check 'refuses it, giving the limit' ($testLong.Error -match 'at most 4000')
    Check 'uploads nothing' ((Get-TestUploads).Count -eq 0)
    Check 'never prints it' (-not $testLong.Printed.Contains($testMarker) -and -not $testLong.Error.Contains($testMarker))

    Write-Host '==> A notes repo that is not private' -ForegroundColor Cyan
    $testVisibility = 'PUBLIC'
    $testPublic = Invoke-TestQueue "A synthetic draft ($testMarker)."
    $testVisibility = 'PRIVATE'
    Check 'refuses it' ($testPublic.Error -match "^$testOwner/$testRepo is PUBLIC\. Refusing")
    Check 'uploads nothing' ((Get-TestUploads).Count -eq 0)

    Write-Host '==> gh signed in as someone else' -ForegroundColor Cyan
    $testAccount = 'synthetic-someone-else'
    $testOther = Invoke-TestQueue "A synthetic draft ($testMarker)."
    $testAccount = $testOwner
    Check 'refuses it' ($testOther.Error -match 'authenticated as synthetic-someone-else, not')
    Check 'uploads nothing' ((Get-TestUploads).Count -eq 0)
} finally {
    if (Test-Path -LiteralPath $testTemp) { Get-ChildItem -LiteralPath $testTemp -File | Remove-Item; Remove-Item -LiteralPath $testTemp }
}

if ($testFailures.Count) {
    Write-Host "$($testFailures.Count) check(s) failed." -ForegroundColor Red
    exit 1
}
Write-Host 'All checks passed.' -ForegroundColor Green
