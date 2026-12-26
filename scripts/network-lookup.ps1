#Requires -Version 7
<#
.SYNOPSIS
    Look people up from this PC, in the people folder of the notes repo (Butler's
    People since 2.5).

.DESCRIPTION
    Prints only what was asked for:

        -Name     each person whose name or other name matches the text
        -Search   people with a saved record that holds every word
        -Self     the owner's own profile

    A profile shows what the app's assistant may read through its tools and no
    more: a contact value never appears. A name that matches more than five people
    lists their names only, and a profile shows the latest ten notes unless
    -AllNotes. Assistant reports are not read. The script writes nothing to disk.

    It reads the plain files in life\people\ beside this checkout (kept current by
    the life-pull hooks), or in -Folder, and asks nothing of GitHub or the owner.
    It stops with an error that names the folder when the folder is missing or
    holds no person's file.

.EXAMPLE
    .\scripts\network-lookup.ps1 -Name 'Synthetic Person', 'Synthetic Other'

.EXAMPLE
    .\scripts\network-lookup.ps1 -Search 'robotics hiring'

.EXAMPLE
    .\scripts\network-lookup.ps1 -Self
#>
[CmdletBinding(DefaultParameterSetName = 'Name')]
param(
    [Parameter(Mandatory, ParameterSetName = 'Name', Position = 0)]
    [string[]]$Name,
    [Parameter(Mandatory, ParameterSetName = 'Search')]
    [string]$Search,
    [Parameter(Mandatory, ParameterSetName = 'Self')]
    [switch]$Self,
    # Every note of each person shown, not only the latest ten.
    [switch]$AllNotes,
    # Let -Search find archived people too. Name lookups always include them, marked.
    [switch]$IncludeArchived,
    # The most people a search shows.
    [int]$MaxPeople = 15,
    # The notes repo's people folder; by default life\people beside this checkout.
    [string]$Folder
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'lib\NetworkLookup.ps1')
. (Join-Path $PSScriptRoot 'lib\PeopleFiles.ps1')

if (-not $Folder) { $Folder = Get-LifePeopleFolder }
Assert-LifePeople -Folder $Folder
Write-Host "==> Reading people from $Folder" -ForegroundColor Cyan
$payload = Get-PeopleFromLife -Folder $Folder
Invoke-NetworkLookup -Payload $payload -Name $Name -Search $Search -Self:$Self -AllNotes:$AllNotes -IncludeArchived:$IncludeArchived -MaxPeople $MaxPeople
