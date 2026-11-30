#Requires -Version 7.4
<#
.SYNOPSIS
    Check that queue-draft.ps1 puts a draft in the notes repo's people/drafts/, offline.

.DESCRIPTION
    Runs queue-draft.ps1 against a made-up people folder, with gh replaced by a stand-in that
    keeps each call, so nothing reaches GitHub. The draft must go to people/drafts/ in the notes
    repo, under a name the phone takes (PeopleDrafts.DRAFT_ID), with its text unchanged, and the
    text must never be printed. A draft over the Assistant's limit must be refused before
    anything is uploaded.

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
$testFolder = Join-Path ([IO.Path]::GetTempPath()) "queue-draft-test-people-$([guid]::NewGuid())"
$testCalls = [System.Collections.Generic.List[object]]::new()
$testFailures = [System.Collections.Generic.List[string]]::new()

function Check([string]$What, [bool]$Passed) {
    if ($Passed) { Write-Host "  ok    $What" -ForegroundColor Green } else { Write-Host "  FAIL  $What" -ForegroundColor Red; $testFailures.Add($What) }
}

# Stands in for the GitHub CLI: queue-draft.ps1 finds this function before gh.exe. It signs in as
# the made-up owner, calls every repository private, accepts uploads, and keeps each call's
# arguments and piped body.
function gh {
    $testCall = [pscustomobject]@{ Arguments = @($args | ForEach-Object { "$_" }); Body = (@($input) -join "`n") }
    $testCalls.Add($testCall)
    $global:LASTEXITCODE = 0
    switch -Wildcard ($testCall.Arguments -join ' ') {
        'api user *' { return $testOwner }
        'repo view *' { return 'PRIVATE' }
        'api -X PUT *' { return 'uploaded' }
        default { $global:LASTEXITCODE = 1 }
    }
}

# Runs queue-draft.ps1 on one draft: everything it printed, and the error it stopped with.
function Invoke-TestQueue([string]$TestText) {
    $testCalls.Clear()
    try {
        $testPrinted = $TestText | & $testQueue -Owner $testOwner -LifeRepo $testRepo -Folder $testFolder *>&1 | ForEach-Object { "$_" }
        [pscustomobject]@{ Printed = (@($testPrinted) -join "`n"); Error = '' }
    } catch {
        [pscustomobject]@{ Printed = ''; Error = $_.Exception.Message }
    }
}

function Get-TestUploads { @($testCalls | Where-Object { ($_.Arguments -join ' ') -like 'api -X PUT *' }) }

try {
    New-Item -ItemType Directory -Path $testFolder | Out-Null
    '{"format": "notes-people-person", "version": 1, "person": {"id": 1, "name": "Synthetic Person"}}' |
        Set-Content -LiteralPath (Join-Path $testFolder 'synthetic-person-1.json') -Encoding utf8NoBOM

    Write-Host '==> A draft, with people in the people folder' -ForegroundColor Cyan
    $testRun = Invoke-TestQueue "On 2026-11-30 I talked with Synthetic Person ($testMarker).`r`nThey are made up for this test.  "
    Check 'queues without an error' (-not $testRun.Error)
    $testUploads = Get-TestUploads
    $testTarget = if ($testUploads.Count -eq 1) { $testUploads[0].Arguments[3] } else { '' }
    Check 'uploads one file, to people/drafts/ in the notes repo, named as the phone expects' (
        $testTarget -match "^repos/$testOwner/$testRepo/contents/people/drafts/[0-9]{8}T[0-9]{6}Z-[0-9a-f]{8}\.txt$")
    Check 'checks first that the notes repo is private' (
        @($testCalls | Where-Object { ($_.Arguments -join ' ') -like "repo view $testOwner/$testRepo *" }).Count -eq 1)
    Check "never asks for Network App's repository" (-not @($testCalls | Where-Object { ($_.Arguments -join ' ') -match 'network-app-data|inbox' }))
    $testBody = if ($testUploads.Count -eq 1) { $testUploads[0].Body | ConvertFrom-Json } else { $null }
    $testSent = if ($testBody) { [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($testBody.content)) } else { '' }
    Check 'uploads the text on main, trimmed and with plain line ends' (
        $testBody -and $testBody.branch -eq 'main' -and $testSent -ceq "On 2026-11-30 I talked with Synthetic Person ($testMarker).`nThey are made up for this test.")
    Check 'says where the draft went' ($testRun.Printed -match "people/drafts/[0-9]{8}T[0-9]{6}Z-[0-9a-f]{8}\.txt in $testOwner/$testRepo")
    Check 'never prints the draft' (-not $testRun.Printed.Contains($testMarker) -and -not $testRun.Error.Contains($testMarker))

    Write-Host '==> A draft over the limit' -ForegroundColor Cyan
    $testLong = Invoke-TestQueue ("$testMarker " + ('x' * 4000))
    Check 'refuses it, giving the limit' ($testLong.Error -match 'at most 4000')
    Check 'uploads nothing' ((Get-TestUploads).Count -eq 0)
    Check 'never prints it' (-not $testLong.Printed.Contains($testMarker) -and -not $testLong.Error.Contains($testMarker))
} finally {
    if (Test-Path -LiteralPath $testFolder) { Get-ChildItem -LiteralPath $testFolder -File | Remove-Item; Remove-Item -LiteralPath $testFolder }
}

if ($testFailures.Count) {
    Write-Host "$($testFailures.Count) check(s) failed." -ForegroundColor Red
    exit 1
}
Write-Host 'All checks passed.' -ForegroundColor Green
