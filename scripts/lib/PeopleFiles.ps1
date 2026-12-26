# Reading People's files in the notes repo (life) on this machine: one JSON file per person in
# life\people\, written by Butler's People tab on the phone since 2.5 (PeopleFiles.kt there), and
# kept current on this PC by the life-pull hooks. Used by network-lookup.ps1. Dot-source it.

function Get-LifePeopleFolder {
    <#
    life\people beside this checkout. $PSScriptRoot is this file's folder, scripts\lib, so the
    folder that holds both checkouts is three up: <projects>\note_taking_app\scripts\lib ->
    <projects>\life\people (two up, as until 2026-11-29, found nothing).
    #>
    $projects = Split-Path -Parent (Split-Path -Parent (Split-Path -Parent $PSScriptRoot))
    [IO.Path]::Combine($projects, 'life', 'people')
}

function Test-LifePeople {
    <# Whether the folder holds at least one person's file. #>
    param([Parameter(Mandatory)][string]$Folder)
    if (-not (Test-Path -LiteralPath $Folder -PathType Container)) { return $false }
    $null -ne (Get-ChildItem -LiteralPath $Folder -Filter '*.json' -File | Where-Object Name -ne 'reports.json' | Select-Object -First 1)
}

function Assert-LifePeople {
    <# Stops with an error that names the folder unless it holds people's files. #>
    param([Parameter(Mandatory)][string]$Folder)
    if (-not (Test-Path -LiteralPath $Folder -PathType Container)) {
        throw "There is no people folder at $Folder. Clone the notes repo beside this checkout, or give its people folder with -Folder."
    }
    if (-not (Test-LifePeople -Folder $Folder)) {
        throw "$Folder holds no person's file. Pull the notes repo, or give its people folder with -Folder."
    }
}

function ConvertFrom-RecordDate {
    <# A record's "date" (2026-11-28) as the phone reads it, noon local time in milliseconds; null if there is none. #>
    param($Date)
    $day = [DateTime]::MinValue
    if (-not [DateTime]::TryParseExact("$Date".Trim(), 'yyyy-MM-dd', [Globalization.CultureInfo]::InvariantCulture, 'None', [ref]$day)) { return $null }
    [DateTimeOffset]::new($day.AddHours(12)).ToUnixTimeMilliseconds()
}

function Get-PeopleFromLife {
    <#
    Reads every person's file into one object with a list for each kind of record (people,
    interactions, needs, capabilities, affiliations, facts), which Invoke-NetworkLookup prints
    from. The files hold contact values since 2.7, which the lookup never prints (only
    whether one is saved), and the assistant's reports (reports.json) are not read.
    #>
    param([Parameter(Mandatory)][string]$Folder)
    $people = [System.Collections.Generic.List[object]]::new()
    $newest = [DateTime]::MinValue
    $lists = [ordered]@{}
    foreach ($name in 'interactions', 'needs', 'capabilities', 'affiliations', 'facts') {
        $lists[$name] = [System.Collections.Generic.List[object]]::new()
    }
    $unsaved = 0
    foreach ($file in Get-ChildItem -LiteralPath $Folder -Filter '*.json' -File) {
        if ($file.Name -eq 'reports.json') { continue }
        if ($file.LastWriteTimeUtc -gt $newest) { $newest = $file.LastWriteTimeUtc }
        $doc = Get-Content -LiteralPath $file.FullName -Raw -Encoding utf8 | ConvertFrom-Json
        if ($doc.format -ne 'notes-people-person' -or ($null -ne $doc.version -and $doc.version -ne 1)) {
            throw "$($file.Name) was written by a version of Butler that this script does not know. Update this checkout."
        }
        # One file is one person, whose records are theirs whatever "personId" says. What an agent
        # added since the phone's last sync has no ids yet (a new person's file, such as
        # jordan-kim-new.json, or a new record) and may give its day as "date": both show as they
        # will once the phone has taken them in.
        $person = $doc.person
        if ($null -eq $person.id) { $unsaved--; $person | Add-Member -NotePropertyName id -NotePropertyValue $unsaved -Force }
        $people.Add($person)
        foreach ($name in @($lists.Keys)) {
            $time = if ($name -eq 'interactions') { 'occurredAt' } else { 'lastConfirmedAt' }
            foreach ($item in @($doc.$name)) {
                if ($null -eq $item) { continue }
                $item | Add-Member -NotePropertyName personId -NotePropertyValue $person.id -Force
                if ($null -eq $item.$time) { $item | Add-Member -NotePropertyName $time -NotePropertyValue (ConvertFrom-RecordDate $item.date) -Force }
                # What the phone assumes where an agent left it out: a need is open, a position current.
                if ($name -eq 'needs' -and $null -eq $item.status) { $item | Add-Member -NotePropertyName status -NotePropertyValue 'active' -Force }
                if ($name -eq 'affiliations' -and $null -eq $item.current) { $item | Add-Member -NotePropertyName current -NotePropertyValue $true -Force }
                $lists[$name].Add($item)
            }
        }
    }
    [pscustomobject]@{
        # When a person's file last changed on this PC, for the lookup's first line.
        exportedAt    = if ($newest -gt [DateTime]::MinValue) { [DateTimeOffset]::new($newest).ToUnixTimeMilliseconds() } else { $null }
        people        = $people.ToArray()
        interactions  = $lists['interactions'].ToArray()
        needs         = $lists['needs'].ToArray()
        capabilities  = $lists['capabilities'].ToArray()
        affiliations  = $lists['affiliations'].ToArray()
        facts         = $lists['facts'].ToArray()
    }
}
