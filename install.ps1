function Install-Nida {
    $ErrorActionPreference = 'Stop'
    $ProgressPreference = 'SilentlyContinue'

    if (-not [Environment]::Is64BitOperatingSystem) {
        throw 'Nida requires 64-bit Windows 10 or 11.'
    }

    try {
        [Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12 -bor [Net.SecurityProtocolType]::Tls13
    } catch {
        [Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12
    }

    $repo = 'Ahmadelmacho/nida'
    $headers = @{ 'User-Agent' = 'Nida-Installer' }

    $requestedVersion = $env:NIDA_VERSION
    if ($requestedVersion) {
        $versionTag = if ($requestedVersion.StartsWith('v')) { $requestedVersion } else { "v$requestedVersion" }
    } else {
        Write-Host 'Checking latest Nida release...'
        $req = [System.Net.HttpWebRequest]::Create("https://github.com/$repo/releases/latest")
        $req.Method = 'HEAD'
        $req.AllowAutoRedirect = $false
        $req.UserAgent = 'Nida-Installer'
        $resp = $req.GetResponse()
        try {
            $location = $resp.Headers['Location']
        } finally {
            $resp.Close()
        }
        if (-not $location -or $location -notmatch '/releases/tag/([^/?#]+)$') {
            throw 'Could not determine the latest Nida release tag.'
        }
        $versionTag = $Matches[1]
    }

    $downloadBase = "https://github.com/$repo/releases/download/$versionTag"
    $tempDir = Join-Path ([IO.Path]::GetTempPath()) ('nida-install-' + [Guid]::NewGuid().ToString('N'))
    New-Item -ItemType Directory -Path $tempDir -Force | Out-Null

    try {
        $assetName = $null
        $expectedHash = $null
        $checksumsPath = Join-Path $tempDir 'SHA256SUMS.txt'

        try {
            Invoke-WebRequest -Uri "$downloadBase/SHA256SUMS.txt" -OutFile $checksumsPath -Headers $headers -UseBasicParsing
            $entries = @()
            foreach ($line in Get-Content -LiteralPath $checksumsPath) {
                if ($line -match '^\s*([a-fA-F0-9]{64})\s+\*?(.+?)\s*$') {
                    $entries += [PSCustomObject]@{
                        Hash = $Matches[1].ToLowerInvariant()
                        Name = $Matches[2]
                    }
                }
            }

            $selected = $entries | Where-Object { $_.Name -match '(?i)setup\.exe$' -and $_.Name -match '(?i)(x64|windows)' } | Select-Object -First 1
            if (-not $selected) {
                $selected = $entries | Where-Object { $_.Name -match '(?i)setup\.exe$' } | Select-Object -First 1
            }
            if (-not $selected) {
                $selected = $entries | Where-Object { $_.Name -match '(?i)\.msi$' -and $_.Name -match '(?i)(x64|windows)' } | Select-Object -First 1
            }
            if (-not $selected) {
                $selected = $entries | Where-Object { $_.Name -match '(?i)\.msi$' } | Select-Object -First 1
            }
            if ($selected) {
                $assetName = $selected.Name
                $expectedHash = $selected.Hash
            }
        } catch {
            $assetName = $null
            $expectedHash = $null
        }

        if (-not $assetName) {
            $assetName = 'Nida-Windows-x64-setup.exe'
        }

        $installerPath = Join-Path $tempDir $assetName
        Write-Host "Downloading $assetName ($versionTag)..."
        Invoke-WebRequest -Uri "$downloadBase/$assetName" -OutFile $installerPath -Headers $headers -UseBasicParsing

        if ($expectedHash) {
            $actualHash = (Get-FileHash -LiteralPath $installerPath -Algorithm SHA256).Hash.ToLowerInvariant()
            if ($actualHash -ne $expectedHash) {
                throw "SHA-256 checksum mismatch for $assetName. Expected $expectedHash, got $actualHash."
            }
            Write-Host 'Verified SHA-256 checksum.'
        }

        $running = Get-Process -Name 'nida' -ErrorAction SilentlyContinue
        if ($running) {
            Write-Host 'Stopping running Nida...'
            $running | Stop-Process -Force
            $running | Wait-Process -Timeout 10 -ErrorAction SilentlyContinue
        }

        $interactive = $env:NIDA_INTERACTIVE -eq '1'
        Write-Host "Installing Nida $versionTag..."
        if ($installerPath -match '(?i)\.msi$') {
            $msiArgs = if ($interactive) {
                @('/i', "`"$installerPath`"")
            } else {
                @('/i', "`"$installerPath`"", '/qn', '/norestart')
            }
            $proc = Start-Process -FilePath 'msiexec.exe' -ArgumentList $msiArgs -Wait -PassThru
        } else {
            if ($interactive) {
                $proc = Start-Process -FilePath $installerPath -Wait -PassThru
            } else {
                $proc = Start-Process -FilePath $installerPath -ArgumentList '/S' -Wait -PassThru
            }
        }

        if ($proc.ExitCode -ne 0) {
            throw "Installer failed with exit code $($proc.ExitCode)."
        }

        Write-Host "Nida $versionTag installed."

        $exePath = Join-Path $env:LOCALAPPDATA 'Nida\nida.exe'
        if ((Test-Path -LiteralPath $exePath) -and ($env:NIDA_NO_LAUNCH -ne '1')) {
            Start-Process -FilePath $exePath
        }
    } finally {
        Remove-Item -LiteralPath $tempDir -Recurse -Force -ErrorAction SilentlyContinue
    }
}

Install-Nida
