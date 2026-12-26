#Requires -Version 7
<#
.SYNOPSIS
    Check the network lookup against a made-up people folder.

.DESCRIPTION
    Writes obviously synthetic people as the files Butler's People keeps in the notes
    repo (one per person, and the assistant's reports), then runs
    lib\NetworkLookup.ps1 on what lib\PeopleFiles.ps1 reads from them: name,
    other-name, and word-order matches, searches with and without archived people,
    the owner's profile, the names-only list for a broad name, the notes limit, the
    keep-in-touch line, what an agent adds before the phone's next sync, and that no contact value or
    assistant report is ever printed. Then it runs network-lookup.ps1 itself on that
    folder, on a missing folder, and on a folder without people, with gh replaced by
    a stand-in that fails, so a run that reached for GitHub would show.

    It needs no GitHub access or real data, opens no window, and deletes its
    temporary folders at the end. Exits 1 when a check fails.

.EXAMPLE
    .\scripts\test-network-lookup.ps1
#>
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'lib\NetworkLookup.ps1')
. (Join-Path $PSScriptRoot 'lib\PeopleFiles.ps1')

$day = 86400000
$start = [DateTimeOffset]::new(2026, 9, 1, 9, 0, 0, [TimeSpan]::Zero).ToUnixTimeMilliseconds()
$email = 'synthetic-contact@example.invalid'
$phone = '+00 0000 0000'
$reportText = 'Synthetic report text that must never be printed'

function New-TestPerson([long]$Id, [string]$Name, [hashtable]$More = @{}) {
    $person = [ordered]@{
        id = $Id; name = $Name; location = ''; contact = ''; relationship = ''; tags = ''; notes = ''
        isSelf = $false; archived = $false; createdAt = $start; updatedAt = $start + $Id * $day; aliases = ''
    }
    foreach ($key in $More.Keys) { $person[$key] = $More[$key] }
    $person
}

$people = @(
    New-TestPerson 1 'Synthetic Me' @{ isSelf = $true; contact = $email }
    New-TestPerson 2 'Synthetic Sara' @{ aliases = "Sara S.`n합성 사라"; formerAliases = 'Sara S.'; location = 'Synthetic City'; contact = $phone; tags = 'design'; notes = "First synthetic profile line.`nSecond synthetic profile line." }
    New-TestPerson 3 'Synthetic Archived' @{ archived = $true }
)
$people += foreach ($letter in 'A', 'B', 'C', 'D', 'E', 'F') {
    # Keep in touch (Notes 2.14): B every month and put off, C never; the rest every 3 months, the default.
    $more = switch ($letter) { 'B' { @{ keepInTouchDays = 30; snoozedUntil = '2027-01-05' } } 'C' { @{ keepInTouchDays = 0 } } default { @{} } }
    New-TestPerson (10 + [int][char]$letter - 64) "Synthetic Kim $letter" $more
}

$interactions = foreach ($n in 1..12) {
    $text = if ($n -eq 12) { 'Synthetic Sara asked about robotics hiring in Synthetic City.' } else { "Synthetic note $n about Sara." }
    [ordered]@{ id = 100 + $n; personId = 2; note = $text; occurredAt = $start + $n * $day; createdAt = $start + $n * $day; origin = ($n -eq 12 ? 'assistant' : 'manual') }
}
$interactions += [ordered]@{ id = 200; personId = 3; note = 'The archived person once mentioned robotics.'; occurredAt = $start; createdAt = $start; origin = 'manual' }
$longNote = ('Synthetic filler sentence. ' * 15) + 'The synthetic team discussed robotics budgets. ' + ('More synthetic filler. ' * 20)
$interactions += [ordered]@{ id = 300; personId = 12; note = $longNote; occurredAt = $start; createdAt = $start; origin = 'manual' }

# Every made-up record by kind, written below as people's files.
$records = [ordered]@{
    interactions  = $interactions
    needs         = @(
        [ordered]@{ id = 1; personId = 2; text = 'Looking for a robotics mentor'; status = 'active'; lastConfirmedAt = $start + 12 * $day; createdAt = $start; sourceInteractionId = 112; helpedAt = $start + 14 * $day }
        [ordered]@{ id = 2; personId = 1; text = 'Find speakers for a synthetic meetup'; status = 'active'; lastConfirmedAt = $start; createdAt = $start; sourceInteractionId = $null; helpedAt = $null }
    )
    capabilities  = @(
        [ordered]@{ id = 1; personId = 11; text = 'Runs a synthetic robotics lab'; lastConfirmedAt = $start; createdAt = $start; active = $true; sourceInteractionId = $null }
    )
    affiliations  = @(
        [ordered]@{ id = 1; personId = 2; organization = 'Example Labs'; role = 'Synthetic designer'; current = $true; kind = 'work'; lastConfirmedAt = $start; createdAt = $start; sourceInteractionId = $null }
        [ordered]@{ id = 2; personId = 2; organization = 'Example University'; role = 'MSc'; current = $false; kind = 'education'; lastConfirmedAt = $start; createdAt = $start; sourceInteractionId = $null }
    )
    facts         = @(
        [ordered]@{ id = 1; personId = 2; text = 'Moving to Synthetic Town in December.'; lastConfirmedAt = $start + 12 * $day; createdAt = $start; sourceInteractionId = 112 }
    )
    feedback      = @(
        [ordered]@{ id = 1; stage = 'agent'; label = 'other'; note = $reportText; userMessage = $reportText; assistantMessage = $reportText; assistantDetail = ''; appVersion = '0.0.0'; createdAt = $start }
    )
}

$failures = [System.Collections.Generic.List[string]]::new()
$everything = [System.Text.StringBuilder]::new()
function Check([string]$What, [bool]$Passed) {
    if ($Passed) { Write-Host "  ok    $What" -ForegroundColor Green } else { Write-Host "  FAIL  $What" -ForegroundColor Red; $failures.Add($What) }
}
function Lookup([hashtable]$Options) {
    $text = @(Invoke-NetworkLookup -Payload $script:fromFiles @Options) -join "`n"
    [void]$everything.AppendLine($text)
    $text
}

# Stands in for the GitHub CLI while network-lookup.ps1 runs: it keeps each call and fails, so a
# run that reached for GitHub, as the old way to Network App's backup did, shows here.
$ghCalls = [System.Collections.Generic.List[string]]::new()
function gh { $ghCalls.Add("$args"); $global:LASTEXITCODE = 1 }

# Runs network-lookup.ps1 itself: everything it printed, and the error it stopped with.
function Invoke-LookupScript([hashtable]$Options) {
    try {
        $text = @(& (Join-Path $PSScriptRoot 'network-lookup.ps1') @Options *>&1 | ForEach-Object { "$_" }) -join "`n"
        [void]$everything.AppendLine($text)
        [pscustomobject]@{ Printed = $text; Error = '' }
    } catch {
        [pscustomobject]@{ Printed = ''; Error = $_.Exception.Message }
    }
}

$folderPath = Join-Path ([IO.Path]::GetTempPath()) "network-lookup-test-people-$([guid]::NewGuid())"
$emptyPath = Join-Path ([IO.Path]::GetTempPath()) "network-lookup-test-empty-$([guid]::NewGuid())"
try {
    Write-Host '==> The notes repo''s people folder' -ForegroundColor Cyan
    # The files Butler's People writes (PeopleFiles.kt): one per person, with contact values since 2.7, and the reports.
    New-Item -ItemType Directory -Path $folderPath | Out-Null
    foreach ($person in $people) {
        $id = $person.id
        $own = [ordered]@{}
        foreach ($key in $person.Keys) { $own[$key] = $person[$key] }
        $doc = [ordered]@{
            format         = 'notes-people-person'
            version        = 1
            schemaVersion  = 10
            person         = $own
            affiliations   = @($records.affiliations | Where-Object { $_.personId -eq $id })
            interactions   = @($records.interactions | Where-Object { $_.personId -eq $id })
            needs          = @($records.needs | Where-Object { $_.personId -eq $id })
            capabilities   = @($records.capabilities | Where-Object { $_.personId -eq $id })
            facts          = @($records.facts | Where-Object { $_.personId -eq $id })
        }
        $doc | ConvertTo-Json -Depth 6 | Set-Content -LiteralPath (Join-Path $folderPath "person-$id.json") -Encoding utf8NoBOM
    }
    [ordered]@{ format = 'notes-people-reports'; version = 1; reports = @($records.feedback) } | ConvertTo-Json -Depth 6 |
        Set-Content -LiteralPath (Join-Path $folderPath 'reports.json') -Encoding utf8NoBOM
    Check 'looks in life\people beside the checkout by default' ((Get-LifePeopleFolder) -eq [IO.Path]::Combine((Split-Path -Parent (Split-Path -Parent $PSScriptRoot)), 'life', 'people'))
    Check 'sees that the folder holds people' (Test-LifePeople -Folder $folderPath)
    $script:fromFiles = Get-PeopleFromLife -Folder $folderPath
    Check 'reads every person from the files' (@($fromFiles.people).Count -eq 9)

    Write-Host '==> Name lookups' -ForegroundColor Cyan
    $sara = Lookup @{ Name = @('Synthetic Sara') }
    Check 'says it read the people folder, and when it last changed' ($sara -match "Read from the notes repo's people folder, last changed on this PC \d{4}-\d{2}-\d{2}")
    Check 'shows the profile with other names' ($sara.Contains('== Synthetic Sara') -and $sara.Contains('Other names: Sara S.; 합성 사라'))
    Check 'says a contact is saved without showing it' ($sara.Contains('Contact saved: yes'))
    Check 'shows positions and education' ($sara.Contains('Synthetic designer at Example Labs (current') -and $sara.Contains('MSc at Example University (past'))
    Check 'shows a need with its help date and source note' ($sara -match '\[open\] Looking for a robotics mentor \(confirmed [\d-]+; helped [\d-]+; from the note of [\d-]+\)')
    Check 'keeps a multi-line value under its label' ($sara -match "First synthetic profile line\.\n\s+Second synthetic profile line\.")
    Check 'shows the latest ten notes and says how many more' ($sara.Contains('Notes, newest first (10 of 12; add -AllNotes for the rest)'))
    Check 'labels a note the Assistant saved' ($sara.Contains(', saved by the Assistant: Synthetic Sara asked about robotics hiring'))
    $allNotes = Lookup @{ Name = @('Synthetic Sara'); AllNotes = $true }
    Check '-AllNotes shows every note' (([regex]::Matches($allNotes, 'Synthetic note \d+ about Sara')).Count -eq 11 -and -not $allNotes.Contains('of 12'))
    Check 'finds a person by an other name in Hangul' ((Lookup @{ Name = @('사라') }).Contains('== Synthetic Sara'))
    Check 'finds a person by name words in any order' ((Lookup @{ Name = @('sara synthetic') }).Contains('== Synthetic Sara'))
    $twice = Lookup @{ Name = @('Synthetic Sara', 'Sara S.') }
    Check 'shows a person found twice once' (([regex]::Matches($twice, '== Synthetic Sara')).Count -eq 1)
    $kims = Lookup @{ Name = @('Synthetic Kim') }
    Check 'lists only names when a name matches many people' ($kims.Contains('6 people match ''Synthetic Kim''') -and -not $kims.Contains('Contact saved'))
    Check 'says when nobody matches' ((Lookup @{ Name = @('Nobody Here') }).Contains('No one is saved under a name like ''Nobody Here''.'))
    Check 'marks an archived person' ((Lookup @{ Name = @('Synthetic Archived') }).Contains('== Synthetic Archived (archived)'))

    Write-Host '==> Keep in touch' -ForegroundColor Cyan
    Check 'shows the default rhythm, the last talk, and the next reminder' ($sara.Contains("Keep in touch: every 3 months (everyone's default); last talk 2026-09-13; next reminder 2026-12-12"))
    Check 'shows a rhythm of their own and a put-off' ((Lookup @{ Name = @('Synthetic Kim B') }).Contains('Keep in touch: every month; last talk 2026-09-01; put off until 2027-01-05; next reminder 2027-01-05'))
    Check 'shows never' ((Lookup @{ Name = @('Synthetic Kim C') }).Contains('Keep in touch: never; no talk saved, added 2026-09-01'))
    Check 'says when someone is due' ((Format-KeepInTouch (New-NetworkIndex $fromFiles) ($fromFiles.people | Where-Object id -EQ 2) -Today ([DateTime]'2026-12-20')).EndsWith('next reminder 2026-12-12 (due now)'))
    Check 'shows no reminder for the owner or an archived person' (-not (Lookup @{ Self = $true }).Contains('Keep in touch') -and -not (Lookup @{ Name = @('Synthetic Archived') }).Contains('Keep in touch'))

    Write-Host '==> Searches and the owner' -ForegroundColor Cyan
    $search = Lookup @{ Search = 'robotics' }
    Check 'search finds records in needs, notes, and capabilities' ($search.Contains('== Synthetic Sara - Synthetic designer at Example Labs') -and $search.Contains('== Synthetic Kim A') -and $search.Contains('Need or goal: [open] Looking for a robotics mentor'))
    Check 'search ranks the person with most matches first' ($search.IndexOf('== Synthetic Sara') -lt $search.IndexOf('== Synthetic Kim A'))
    $excerpt = @($search -split "`n" | Where-Object { $_.Contains('robotics budgets') })
    Check 'search cuts a long note to the part that matched' ($excerpt.Count -eq 1 -and $excerpt[0] -match ': \.\.\..*robotics budgets.*\.\.\.$' -and $excerpt[0].Length -lt $longNote.Length)
    Check 'search leaves archived people out' (-not $search.Contains('Synthetic Archived') -and $search.Contains('Archived people are left out'))
    Check 'search with -IncludeArchived finds them' ((Lookup @{ Search = 'robotics'; IncludeArchived = $true }).Contains('== Synthetic Archived (archived)'))
    Check 'search needs every word in one record' ((Lookup @{ Search = 'robotics town' }).Contains('Nothing saved matches every word'))
    $me = Lookup @{ Self = $true }
    Check 'shows the owner''s own profile' ($me.Contains('== Synthetic Me (you)') -and $me.Contains('Find speakers for a synthetic meetup'))

    Write-Host '==> What an agent adds before the phone''s next sync' -ForegroundColor Cyan
    # Since Notes 2.7: a new person's file without ids, and a record without an id in a person's
    # file, each with its day as "date".
    @'
{"format": "notes-people-person", "version": 1,
 "person": {"name": "Synthetic Newcomer", "location": "Synthetic Town"},
 "interactions": [{"note": "Met Synthetic Newcomer at a synthetic meetup.", "date": "2026-11-28", "origin": "assistant"}],
 "needs": [{"text": "Synthetic Newcomer needs a synthetic designer.", "date": "2026-11-28"}]}
'@ | Set-Content -LiteralPath (Join-Path $folderPath 'synthetic-newcomer-new.json') -Encoding utf8NoBOM
    $saraFile = Join-Path $folderPath 'person-2.json'
    $saraDoc = Get-Content -LiteralPath $saraFile -Raw | ConvertFrom-Json
    $saraDoc.facts = @($saraDoc.facts) + [pscustomobject]@{ text = 'Synthetic Sara started a synthetic pottery course.'; date = '2026-11-27' }
    $saraDoc | ConvertTo-Json -Depth 6 | Set-Content -LiteralPath $saraFile -Encoding utf8NoBOM
    $script:fromFiles = Get-PeopleFromLife -Folder $folderPath
    $newcomer = Lookup @{ Name = @('Synthetic Newcomer') }
    Check 'shows a new person an agent added, with their records and days' ($newcomer.Contains('== Synthetic Newcomer') -and $newcomer.Contains('2026-11-28, saved by the Assistant: Met Synthetic Newcomer') -and $newcomer.Contains('[open] Synthetic Newcomer needs a synthetic designer. (confirmed 2026-11-28)'))
    Check 'shows a record an agent added without an id' ((Lookup @{ Name = @('Synthetic Sara') }).Contains('Synthetic Sara started a synthetic pottery course. (confirmed 2026-11-27)'))
    Check 'keeps an agent''s new records on their own person' (-not (Lookup @{ Name = @('Synthetic Kim A') }).Contains('Newcomer') -and -not $newcomer.Contains('pottery'))

    Write-Host '==> network-lookup.ps1 itself' -ForegroundColor Cyan
    $run = Invoke-LookupScript @{ Name = @('Synthetic Sara'); Folder = $folderPath }
    Check 'prints a profile from the people folder' (-not $run.Error -and $run.Printed.Contains("Read from the notes repo's people folder") -and $run.Printed.Contains('== Synthetic Sara'))
    $missingPath = Join-Path $folderPath 'no-such-folder'
    $missing = Invoke-LookupScript @{ Self = $true; Folder = $missingPath }
    Check 'stops on a missing people folder, naming it' ($missing.Error.StartsWith("There is no people folder at $missingPath."))
    New-Item -ItemType Directory -Path $emptyPath | Out-Null
    Copy-Item -LiteralPath (Join-Path $folderPath 'reports.json') -Destination $emptyPath
    $empty = Invoke-LookupScript @{ Self = $true; Folder = $emptyPath }
    Check 'stops on a folder without people''s files, naming it' ($empty.Error.StartsWith("$emptyPath holds no person's file."))
    Check 'never calls GitHub' ($ghCalls.Count -eq 0)

    Write-Host '==> Never printed' -ForegroundColor Cyan
    $printed = $everything.ToString()
    Check 'no contact value in any output' (-not $printed.Contains($email) -and -not $printed.Contains($phone))
    Check 'no assistant report in any output' (-not $printed.Contains($reportText))
} finally {
    foreach ($testPath in $folderPath, $emptyPath) {
        if (Test-Path -LiteralPath $testPath) { Get-ChildItem -LiteralPath $testPath -File | Remove-Item; Remove-Item -LiteralPath $testPath }
    }
}

if ($failures.Count) {
    Write-Host "$($failures.Count) check(s) failed." -ForegroundColor Red
    exit 1
}
Write-Host 'All checks passed.' -ForegroundColor Green
