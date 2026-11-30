# The check queue-draft.ps1 makes before it uploads anything about people: the GitHub CLI is
# signed in as the owner, and the repository is private. Dot-source it.

function Assert-NetworkDataRepository {
    <# Checks that gh is signed in as the owner and that the repository is private. #>
    param(
        [Parameter(Mandatory)][string]$Owner,
        [Parameter(Mandatory)][string]$Repo,
        # What the caller does with network data, for the refusal.
        [string]$Action = 'write network data to'
    )
    $account = (gh api user --jq '.login' 2>$null)
    if ($LASTEXITCODE -ne 0) { throw 'GitHub CLI is not authenticated. Run: gh auth login' }
    if ($account.Trim() -ne $Owner) { throw "GitHub CLI is authenticated as $account, not $Owner." }

    $visibility = (gh repo view "$Owner/$Repo" --json visibility --jq '.visibility' 2>$null)
    if ($LASTEXITCODE -ne 0) { throw "Repository $Owner/$Repo was not found." }
    if ($visibility.Trim() -ne 'PRIVATE') {
        throw "$Owner/$Repo is $visibility. Refusing to $Action a repository that is not private."
    }
}
