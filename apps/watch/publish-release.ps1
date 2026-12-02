param(
    [Parameter(Mandatory = $true)][string]$ApkPath,
    [Parameter(Mandatory = $true)][int]$VersionCode,
    [Parameter(Mandatory = $true)][string]$VersionName,
    [string]$Notes = "",
    [string]$Repo = "stkevintan/still.fail",
    [string]$TargetBranch = "watch-core"
)

$ErrorActionPreference = "Stop"

$item = Get-Item -LiteralPath $ApkPath
$file = $item.Name
$size = $item.Length
$sha256 = (Get-FileHash -LiteralPath $item.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
$tag = "watch-v$VersionName"

$meta = [ordered]@{
    versionCode = $VersionCode
    versionName = $VersionName
    tag         = $tag
    file        = $file
    size        = $size
    sha256      = $sha256
    notes       = $Notes
    publishedAt = (Get-Date).ToUniversalTime().ToString("yyyy-MM-ddTHH:mm:ssZ")
}

$tmpDir = Join-Path ([System.IO.Path]::GetTempPath()) ("sf-watch-rel-" + [guid]::NewGuid().ToString("N"))
New-Item -ItemType Directory -Force -Path $tmpDir | Out-Null
try {
    $latestPath = Join-Path $tmpDir "latest.json"
    [System.IO.File]::WriteAllText($latestPath, ($meta | ConvertTo-Json -Depth 4), [System.Text.UTF8Encoding]::new($false))

    Write-Host "Publishing $tag ($file, $size bytes, sha256=$sha256)..."
    $exists = $true
    gh release view $tag --repo $Repo *> $null
    if ($LASTEXITCODE -ne 0) { $exists = $false }

    if ($exists) {
        gh release upload $tag $item.FullName $latestPath --repo $Repo --clobber
    } else {
        $releaseNotes = if ([string]::IsNullOrWhiteSpace($Notes)) { "still.fail Watch v$VersionName" } else { $Notes }
        gh release create $tag $item.FullName $latestPath --repo $Repo --target $TargetBranch --title "still.fail Watch v$VersionName" --notes $releaseNotes
    }
    if ($LASTEXITCODE -ne 0) { throw "Failed to publish $tag" }

    $latestExists = $true
    gh release view watch-latest --repo $Repo *> $null
    if ($LASTEXITCODE -ne 0) { $latestExists = $false }

    if ($latestExists) {
        gh release upload watch-latest $latestPath --repo $Repo --clobber
    } else {
        gh release create watch-latest $latestPath --repo $Repo --target $TargetBranch --title "still.fail Watch Latest Metadata" --notes "Pointer metadata for watch auto-update (latest.json)."
    }
    if ($LASTEXITCODE -ne 0) { throw "Failed to update watch-latest" }

    Write-Host "Published $tag and updated watch-latest."
} finally {
    Remove-Item -Recurse -Force -ErrorAction SilentlyContinue $tmpDir
}
