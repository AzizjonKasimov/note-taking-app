#Requires -Version 7.4
<#
.SYNOPSIS
    Queue a draft for the assistant in Butler, as a file in the notes repo's people/drafts/.

.DESCRIPTION
    Sessions on this PC use this to hand an update to the phone without copy and
    paste. The draft goes to the notes repo's people/drafts/ on GitHub as a plain
    text file named after when it was queued. After the phone's next sync, Butler
    shows it above the box on Today, sends nothing until the user taps Send, and
    deletes the file once the draft is used.

    Before anything is uploaded, gh must be signed in as the owner and the notes
    repo must be private. The draft comes from the pipeline or from -Path, never
    from a command-line argument, and it is never printed, logged, or written
    anywhere else: the script prints only its length and the file's name.

    -WhatIf makes the same checks and says where the draft would go, without
    uploading it.

.EXAMPLE
    @'
    On 2026-10-21 at the Daejeon Global Tech Coffee meetup I talked with Jane Doe (product designer at Brightline). ...
    '@ | .\scripts\queue-draft.ps1

.EXAMPLE
    .\scripts\queue-draft.ps1 -Path draft.txt

.EXAMPLE
    .\scripts\queue-draft.ps1 -Path draft.txt -WhatIf
#>
[CmdletBinding(SupportsShouldProcess)]
param(
    # One draft, piped in. Several piped lines are joined into one draft.
    [Parameter(ValueFromPipeline = $true)]
    [AllowEmptyString()]
    [string]$Draft,

    # A UTF-8 text file holding one draft.
    [string]$Path,

    [string]$Owner = 'AzizjonKasimov',
    # The notes repo, which holds People's files and their drafts folder.
    [string]$LifeRepo = 'life',
    [string]$Branch = 'main'
)

begin {
    $ErrorActionPreference = 'Stop'
    # Assert-NetworkDataRepository: gh is the owner's, and the repo is private.
    . (Join-Path $PSScriptRoot 'lib\NetworkDataRepository.ps1')
    # The Assistant's limit, AgentClient.MAX_INPUT_CHARACTERS in the app.
    $maxCharacters = 4000
    $pieces = [System.Collections.Generic.List[string]]::new()

    # Runs gh with the body piped in and keeps its error text apart, since a 409 is worth another try.
    function Invoke-GitHub([string[]]$Arguments, [string]$Body) {
        $records = $Body | gh @Arguments 2>&1
        $code = $LASTEXITCODE
        $errors = @($records | Where-Object { $_ -is [System.Management.Automation.ErrorRecord] } | ForEach-Object { "$_" })
        [pscustomobject]@{ Code = $code; Error = ($errors -join ' ').Trim() }
    }
}

process {
    # An unbound [string] is '', so only count what was really piped; blank piped lines are kept.
    if ($PSBoundParameters.ContainsKey('Draft')) { $pieces.Add($Draft) }
}

end {
    if ($Path -and $pieces.Count -gt 0) { throw 'Pipe the draft in or pass -Path, not both.' }
    $text = if ($Path) {
        [System.IO.File]::ReadAllText((Resolve-Path -LiteralPath $Path).ProviderPath, [System.Text.UTF8Encoding]::new($false))
    } else {
        $pieces -join "`n"
    }
    $text = ($text -replace "`r`n", "`n" -replace "`r", "`n").Trim()
    if (-not $text) { throw 'The draft is empty. Pipe it in or pass -Path.' }
    if ($text.Length -gt $maxCharacters) {
        throw "The draft is $($text.Length) characters, and the Assistant takes at most $maxCharacters. Split it into several drafts."
    }

    Assert-NetworkDataRepository -Owner $Owner -Repo $LifeRepo -Action 'queue a draft to'
    $id = [Convert]::ToHexString([System.Security.Cryptography.RandomNumberGenerator]::GetBytes(4)).ToLowerInvariant()
    $name = '{0}-{1}.txt' -f [DateTime]::UtcNow.ToString("yyyyMMdd'T'HHmmss'Z'"), $id
    # -WhatIf stops here, after the checks, and names where the draft would go (never its text).
    if (-not $PSCmdlet.ShouldProcess("people/drafts/$name in $Owner/$LifeRepo", "Queue a $($text.Length)-character draft")) { return }

    $body = [ordered]@{
        message = 'People: draft from the PC'
        branch  = $Branch
        content = [Convert]::ToBase64String([Text.UTF8Encoding]::new($false).GetBytes($text))
    } | ConvertTo-Json -Compress
    for ($attempt = 1; ; $attempt++) {
        $upload = Invoke-GitHub @('api', '-X', 'PUT', "repos/$Owner/$LifeRepo/contents/people/drafts/$name", '--input', '-', '--jq', '.content.path') $body
        if ($upload.Code -eq 0) { break }
        # The phone pushes to the same branch when it syncs; a collision is worth another try.
        if ($attempt -lt 3 -and $upload.Error -match 'HTTP 409') {
            Start-Sleep -Seconds 2
            continue
        }
        throw "Could not upload the draft: $($upload.Error)"
    }
    Write-Host "Queued a $($text.Length)-character draft as people/drafts/$name in $Owner/$LifeRepo. Butler shows it above the box on Today after the phone's next sync." -ForegroundColor Green
}
