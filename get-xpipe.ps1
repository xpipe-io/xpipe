<#
    .SYNOPSIS
    Downloads and installs XPipe on the local machine.

    .DESCRIPTION
    Retrieves the XPipe msi for the latest or a specified version, and
    downloads and installs the application to the local machine.
#>
[CmdletBinding(DefaultParameterSetName = 'Default')]
param(
    # Specifies a target version of XPipe to install. By default, the latest
    # stable version is installed.
    [Parameter(Mandatory = $false)]
    [string]
    $XPipeVersion = $xpipeVersion,

    # If set, will download releases from the staging repository instead.
    [Parameter(Mandatory = $false)]
    [switch]
    $UseStageDownloads = $useStageDownloads
)

#region Functions

function Get-Downloader {
    <#
    .SYNOPSIS
    Gets a System.Net.WebClient that respects relevant proxies to be used for
    downloading data.

    .DESCRIPTION
    Retrieves a WebClient object that is pre-configured according to specified
    environment variables for any proxy and authentication for the proxy.
    Proxy information may be omitted if the target URL is considered to be
    bypassed by the proxy (originates from the local network.)

    .PARAMETER Url
    Target URL that the WebClient will be querying. This URL is not queried by
    the function, it is only a reference to determine if a proxy is needed.

    .EXAMPLE
    Get-Downloader -Url $fileUrl

    Verifies whether any proxy configuration is needed, and/or whether $fileUrl
    is a URL that would need to bypass the proxy, and then outputs the
    already-configured WebClient object.
    #>
    [CmdletBinding()]
    param(
        [Parameter(Mandatory = $false)]
        [string]
        $Url
    )

    $downloader = New-Object System.Net.WebClient

    $defaultCreds = [System.Net.CredentialCache]::DefaultCredentials
    if ($defaultCreds) {
        $downloader.Credentials = $defaultCreds
    }

    $downloader
}

function Request-File {
    <#
    .SYNOPSIS
    Downloads a file from a given URL.

    .DESCRIPTION
    Downloads a target file from a URL to the specified local path.
    Any existing proxy that may be in use will be utilised.

    .PARAMETER Url
    URL of the file to download from the remote host.

    .PARAMETER File
    Local path for the file to be downloaded to.

    Downloads the file to the path specified in $targetFile.
    #>
    [CmdletBinding()]
    param(
        [Parameter(Mandatory = $false)]
        [string]
        $Url,

        [Parameter(Mandatory = $false)]
        [string]
        $File
    )

    Write-Host "Downloading $url to $file"
    try {
        (Get-Downloader $url).DownloadFile($url, $file)
    } catch {
        throw "Download failed: $($_.Exception.Message)"
    }
}


function Uninstall {
    [CmdletBinding()]
    param()

    # Quick heuristic to see whether is can be possibly installed
    if (-not ((Test-Path "$env:LOCALAPPDATA\$ProductName" -PathType Container) -or (Test-Path "$env:ProgramFiles\$ProductName" -PathType Container))) {
        return
    }

    Write-Host "Looking for previous $ProductName installations ..."

    $cim = Get-CimInstance Win32_Product | Where {$_.Name -eq "$ProductName" } | Select-Object -First 1
    if ($cim) {
        $message = @(
            "Uninstalling existing $ProductName $($cim.Version) installation ..."
        ) -join [Environment]::NewLine
        Write-Host $message
        $cimResult = Invoke-CimMethod -InputObject $cim -Name Uninstall
        if ($cimResult.ReturnValue) {
            Write-Host "Uninstallation failed: Code $($cimResult.ReturnValue)"
            exit
        }
    }
}

#endregion Functions

#region Pre-check

if ($UseStageDownloads) {
    $XPipeRepoUrl = "https://github.com/xpipe-io/xpipe-ptb"
    $ProductName = "XPipe PTB"
} else {
    $XPipeRepoUrl = "https://github.com/xpipe-io/xpipe"
    $ProductName = "XPipe"
}

if ($XPipeVersion) {
    $XPipeDownloadUrl = "$XPipeRepoUrl/releases/download/$XPipeVersion"
} else {
    $XPipeDownloadUrl = "$XPipeRepoUrl/releases/latest/download"
}

#endregion Pre-check

#region Setup

$RawArch = [System.Runtime.InteropServices.RuntimeInformation,mscorlib]::OSArchitecture.ToString().ToLower();
$Arch = If ($RawArch -eq "x64") {"x86_64"} Else {"arm64"}
$XPipeDownloadUrl = "$XPipeDownloadUrl/xpipe-installer-windows-$($Arch).msi"

if (-not $env:TEMP) {
    $env:TEMP = Join-Path $env:SystemDrive -ChildPath 'temp'
}

$tempDir = $env:TEMP

if (-not (Test-Path $tempDir -PathType Container)) {
    $null = New-Item -Path $tempDir -ItemType Directory
}

#endregion Setup

#region Download

$file = Join-Path $tempDir "xpipe-installer.msi"
Write-Host "Getting $ProductName from $XPipeRepoUrl."
Request-File -Url $XPipeDownloadUrl -File $file

#endregion Download

# Only uninstall once the new version is available
Uninstall

#region Install XPipe

Write-Host "Installing $ProductName ..."

# Wait for completion
# The file variable can contain spaces, so we have to accommodate for that
Start-Process -FilePath "msiexec" -Wait -ArgumentList "/i", "`"$file`"", "/quiet", "/norestart"

# Update current process PATH environment variable
$env:Path=(
    [System.Environment]::GetEnvironmentVariable("Path", "Machine"),
    [System.Environment]::GetEnvironmentVariable("Path", "User")
) -match '.' -join ';'

Write-Host
Write-Host "$ProductName has been successfully installed. You should be able to find it in your applications."
Write-Host

# Use absolute path as we can't assume that the user has selected to put XPipe into the Path
# Check for legacy and current location
if (Test-Path "$env:LOCALAPPDATA\$ProductName\xpipe.exe" -PathType Leaf) {
    & "$env:LOCALAPPDATA\$ProductName\xpipe.exe" open
} else {
    & "$env:LOCALAPPDATA\$ProductName\bin\xpipe.exe" open
}

#endregion Install XPipe

# SIG # Begin signature block
# MII2LQYJKoZIhvcNAQcCoII2HjCCNhoCAQExDzANBglghkgBZQMEAgEFADB5Bgor
# BgEEAYI3AgEEoGswaTA0BgorBgEEAYI3AgEeMCYCAwEAAAQQH8w7YFlLCE63JNLG
# KX7zUQIBAAIBAAIBAAIBAAIBADAxMA0GCWCGSAFlAwQCAQUABCD6fTJYeAp8KKHP
# 9DED0rGnQOI86N7iNsGHhd8VDSbTeKCCFHQwggVyMIIDWqADAgECAhB2U/6sdUZI
# k/Xl10pIOk74MA0GCSqGSIb3DQEBDAUAMFMxCzAJBgNVBAYTAkJFMRkwFwYDVQQK
# ExBHbG9iYWxTaWduIG52LXNhMSkwJwYDVQQDEyBHbG9iYWxTaWduIENvZGUgU2ln
# bmluZyBSb290IFI0NTAeFw0yMDAzMTgwMDAwMDBaFw00NTAzMTgwMDAwMDBaMFMx
# CzAJBgNVBAYTAkJFMRkwFwYDVQQKExBHbG9iYWxTaWduIG52LXNhMSkwJwYDVQQD
# EyBHbG9iYWxTaWduIENvZGUgU2lnbmluZyBSb290IFI0NTCCAiIwDQYJKoZIhvcN
# AQEBBQADggIPADCCAgoCggIBALYtxTDdeuirkD0DcrA6S5kWYbLl/6VnHTcc5X7s
# k4OqhPWjQ5uYRYq4Y1ddmwCIBCXp+GiSS4LYS8lKA/Oof2qPimEnvaFE0P31PyLC
# o0+RjbMFsiiCkV37WYgFC5cGwpj4LKczJO5QOkHM8KCwex1N0qhYOJbp3/kbkbuL
# ECzSx0Mdogl0oYCve+YzCgxZa4689Ktal3t/rlX7hPCA/oRM1+K6vcR1oW+9YRB0
# RLKYB+J0q/9o3GwmPukf5eAEh60w0wyNA3xVuBZwXCR4ICXrZ2eIq7pONJhrcBHe
# OMrUvqHAnOHfHgIB2DvhZ0OEts/8dLcvhKO/ugk3PWdssUVcGWGrQYP1rB3rdw1G
# R3POv72Vle2dK4gQ/vpY6KdX4bPPqFrpByWbEsSegHI9k9yMlN87ROYmgPzSwwPw
# jAzSRdYu54+YnuYE7kJuZ35CFnFi5wT5YMZkobacgSFOK8ZtaJSGxpl0c2cxepHy
# 1Ix5bnymu35Gb03FhRIrz5oiRAiohTfOB2FXBhcSJMDEMXOhmDVXR34QOkXZLaRR
# kJipoAc3xGUaqhxrFnf3p5fsPxkwmW8x++pAsufSxPrJ0PBQdnRZ+o1tFzK++Ol+
# A/Tnh3Wa1EqRLIUDEwIrQoDyiWo2z8hMoM6e+MuNrRan097VmxinxpI68YJj8S4O
# JGTfAgMBAAGjQjBAMA4GA1UdDwEB/wQEAwIBhjAPBgNVHRMBAf8EBTADAQH/MB0G
# A1UdDgQWBBQfAL9GgAr8eDm3pbRD2VZQu86WOzANBgkqhkiG9w0BAQwFAAOCAgEA
# Xiu6dJc0RF92SChAhJPuAW7pobPWgCXme+S8CZE9D/x2rdfUMCC7j2DQkdYc8pzv
# eBorlDICwSSWUlIC0PPR/PKbOW6Z4R+OQ0F9mh5byV2ahPwm5ofzdHImraQb2T07
# alKgPAkeLx57szO0Rcf3rLGvk2Ctdq64shV464Nq6//bRqsk5e4C+pAfWcAvXda3
# XaRcELdyU/hBTsz6eBolSsr+hWJDYcO0N6qB0vTWOg+9jVl+MEfeK2vnIVAzX9Rn
# m9S4Z588J5kD/4VDjnMSyiDN6GHVsWbcF9Y5bQ/bzyM3oYKJThxrP9agzaoHnT5C
# JqrXDO76R78aUn7RdYHTyYpiF21PiKAhoCY+r23ZYjAf6Zgorm6N1Y5McmaTgI0q
# 41XHYGeQQlZcIlEPs9xOOe5N3dkdeBBUO27Ql28DtR6yI3PGErKaZND8lYUkqP/f
# obDckUCu3wkzq7ndkrfxzJF0O2nrZ5cbkL/nx6BvcbtXv7ePWu16QGoWzYCELS/h
# AtQklEOzFfwMKxv9cW/8y7x1Fzpeg9LJsy8b1ZyNf1T+fn7kVqOHp53hWVKUQY9t
# W76GlZr/GnbdQNJRSnC0HzNjI3c/7CceWeQIh+00gkoPP/6gHcH1Z3NFhnj0qinp
# J4fGGdvGExTDOUmHTaCX4GUT9Z13Vunas1jHOvLAzYIwggboMIIE0KADAgECAhB3
# vQ4Ft1kLth1HYVMeP3XtMA0GCSqGSIb3DQEBCwUAMFMxCzAJBgNVBAYTAkJFMRkw
# FwYDVQQKExBHbG9iYWxTaWduIG52LXNhMSkwJwYDVQQDEyBHbG9iYWxTaWduIENv
# ZGUgU2lnbmluZyBSb290IFI0NTAeFw0yMDA3MjgwMDAwMDBaFw0zMDA3MjgwMDAw
# MDBaMFwxCzAJBgNVBAYTAkJFMRkwFwYDVQQKExBHbG9iYWxTaWduIG52LXNhMTIw
# MAYDVQQDEylHbG9iYWxTaWduIEdDQyBSNDUgRVYgQ29kZVNpZ25pbmcgQ0EgMjAy
# MDCCAiIwDQYJKoZIhvcNAQEBBQADggIPADCCAgoCggIBAMsg75ceuQEyQ6BbqYoj
# /SBerjgSi8os1P9B2BpV1BlTt/2jF+d6OVzA984Ro/ml7QH6tbqT76+T3PjisxlM
# g7BKRFAEeIQQaqTWlpCOgfh8qy+1o1cz0lh7lA5tD6WRJiqzg09ysYp7ZJLQ8LRV
# X5YLEeWatSyyEc8lG31RK5gfSaNf+BOeNbgDAtqkEy+FSu/EL3AOwdTMMxLsvUCV
# 0xHK5s2zBZzIU+tS13hMUQGSgt4T8weOdLqEgJ/SpBUO6K/r94n233Hw0b6nskEz
# IHXMsdXtHQcZxOsmd/KrbReTSam35sOQnMa47MzJe5pexcUkk2NvfhCLYc+YVaMk
# oog28vmfvpMusgafJsAMAVYS4bKKnw4e3JiLLs/a4ok0ph8moKiueG3soYgVPMLq
# 7rfYrWGlr3A2onmO3A1zwPHkLKuU7FgGOTZI1jta6CLOdA6vLPEV2tG0leis1Ult
# 5a/dm2tjIF2OfjuyQ9hiOpTlzbSYszcZJBJyc6sEsAnchebUIgTvQCodLm3HadNu
# twFsDeCXpxbmJouI9wNEhl9iZ0y1pzeoVdwDNoxuz202JvEOj7A9ccDhMqeC5LYy
# AjIwfLWTyCH9PIjmaWP47nXJi8Kr77o6/elev7YR8b7wPcoyPm593g9+m5XEEofn
# GrhO7izB36Fl6CSDySrC/blTAgMBAAGjggGtMIIBqTAOBgNVHQ8BAf8EBAMCAYYw
# EwYDVR0lBAwwCgYIKwYBBQUHAwMwEgYDVR0TAQH/BAgwBgEB/wIBADAdBgNVHQ4E
# FgQUJZ3Q/FkJhmPF7POxEztXHAOSNhEwHwYDVR0jBBgwFoAUHwC/RoAK/Hg5t6W0
# Q9lWULvOljswgZMGCCsGAQUFBwEBBIGGMIGDMDkGCCsGAQUFBzABhi1odHRwOi8v
# b2NzcC5nbG9iYWxzaWduLmNvbS9jb2Rlc2lnbmluZ3Jvb3RyNDUwRgYIKwYBBQUH
# MAKGOmh0dHA6Ly9zZWN1cmUuZ2xvYmFsc2lnbi5jb20vY2FjZXJ0L2NvZGVzaWdu
# aW5ncm9vdHI0NS5jcnQwQQYDVR0fBDowODA2oDSgMoYwaHR0cDovL2NybC5nbG9i
# YWxzaWduLmNvbS9jb2Rlc2lnbmluZ3Jvb3RyNDUuY3JsMFUGA1UdIAROMEwwQQYJ
# KwYBBAGgMgECMDQwMgYIKwYBBQUHAgEWJmh0dHBzOi8vd3d3Lmdsb2JhbHNpZ24u
# Y29tL3JlcG9zaXRvcnkvMAcGBWeBDAEDMA0GCSqGSIb3DQEBCwUAA4ICAQAldaAJ
# yTm6t6E5iS8Yn6vW6x1L6JR8DQdomxyd73G2F2prAk+zP4ZFh8xlm0zjWAYCImbV
# YQLFY4/UovG2XiULd5bpzXFAM4gp7O7zom28TbU+BkvJczPKCBQtPUzosLp1pnQt
# pFg6bBNJ+KUVChSWhbFqaDQlQq+WVvQQ+iR98StywRbha+vmqZjHPlr00Bid/XSX
# hndGKj0jfShziq7vKxuav2xTpxSePIdxwF6OyPvTKpIz6ldNXgdeysEYrIEtGiH6
# bs+XYXvfcXo6ymP31TBENzL+u0OF3Lr8psozGSt3bdvLBfB+X3Uuora/Nao2Y8nO
# ZNm9/Lws80lWAMgSK8YnuzevV+/Ezx4pxPTiLc4qYc9X7fUKQOL1GNYe6ZAvytOH
# X5OKSBoRHeU3hZ8uZmKaXoFOlaxVV0PcU4slfjxhD4oLuvU/pteO9wRWXiG7n9dq
# cYC/lt5yA9jYIivzJxZPOOhRQAyuku++PX33gMZMNleElaeEFUgwDlInCI2Oor0i
# xxnJpsoOqHo222q6YV8RJJWk4o5o7hmpSZle0LQ0vdb5QMcQlzFSOTUpEYck08T7
# qWPLd0jV+mL8JOAEek7Q5G7ezp44UCb0IXFl1wkl1MkHAHq4x/N36MXU4lXQ0x72
# f1LiSY25EXIMiEQmM2YBRN/kMw4h3mKJSAfa9TCCCA4wggX2oAMCAQICDFa1eYVL
# I+YUH9B6wTANBgkqhkiG9w0BAQsFADBcMQswCQYDVQQGEwJCRTEZMBcGA1UEChMQ
# R2xvYmFsU2lnbiBudi1zYTEyMDAGA1UEAxMpR2xvYmFsU2lnbiBHQ0MgUjQ1IEVW
# IENvZGVTaWduaW5nIENBIDIwMjAwHhcNMjYxMTAzMTY0MTE0WhcNMjcxMjE2MTAx
# OTEyWjCCAVcxHTAbBgNVBA8MFFByaXZhdGUgT3JnYW5pemF0aW9uMRMwEQYDVQQF
# EwpIUkIgNzkxMzAxMRMwEQYLKwYBBAGCNzwCAQMTAkRFMSMwIQYLKwYBBAGCNzwC
# AQITEkJhZGVuLVd1ZXJ0dGVtYmVyZzEaMBgGCysGAQQBgjc8AgEBEwlTdHV0dGdh
# cnQxCzAJBgNVBAYTAkRFMRswGQYDVQQIDBJCYWRlbi1Xw7xydHRlbWJlcmcxFDAS
# BgNVBAcTC0x1ZHdpZ3NidXJnMRowGAYDVQQJExFSZWljaGVydHNoYWxkZSA4MTEn
# MCUGA1UECgweWFBpcGUgVUcgKGhhZnR1bmdzYmVzY2hyw6Rua3QpMScwJQYDVQQD
# DB5YUGlwZSBVRyAoaGFmdHVuZ3NiZXNjaHLDpG5rdCkxHTAbBgkqhkiG9w0BCQEW
# DmhlbGxvQHhwaXBlLmlvMIICIjANBgkqhkiG9w0BAQEFAAOCAg8AMIICCgKCAgEA
# sZy/LhM6arNq8zwkZY+4Mc9TChqzZ3/eANRFP1wMgJG1MF3AeeOEOCQMcRafqR5Y
# uTaSWcu6FxZu3cTv4Yk042pvpxqDTZNE4F1hIurjl2L5oSDtvVe2ZjEbti9M70Ii
# 0DN01s/w4A0T5weSsvA8r0HfBGbGEKen1BDCC+qzUw3Qgc/PnP5xI8e4DRvWTqlB
# 2Zt+Bq/LYUAD/sWTO4f1fBwR0W7+jYHE9qI6xYPOXpGtEDKbrQ3mAUnEZAl3lWc3
# W5lZCoCSmbnMy6s2K7XJZKpfw9poync/w/qw1LqIPck1aPOuxEV0cHtofMWJuJUA
# oGP76DvT6gaBwyEz1nHffqU3kWbTzgxbYYEdd0yDHN44NdnCLbe5rHx86jEiGo7K
# VTOyBcgNuPc+PcxReH9SaoEPVr248zNxux9T6BhA1EKqXfQXje+oDA8u5SZZQBoO
# f+4FCoiBcIxAsPJ8ibNA0Xfdy76fvfqJx53tgWnLFqQUnTPkMYxpb4Pw9F/rKL2Z
# OSyfT/AG7osR5Vr5AZOOkPG1x9QJs6jCfIiDUZRTtyLzAg3L5QqhEl/n4z8P1Ax1
# 0meGr+x5SbZlTbuItkhZvCUbH+nffw52poMjvRftRdETAgMMDeQ1YR3PeJ75G777
# sCIFiTrOufVAy1Gih8PJSRXZe0yEhmif5QHxeII2ybsCAwEAAaOCAdEwggHNMA4G
# A1UdDwEB/wQEAwIHgDCBnwYIKwYBBQUHAQEEgZIwgY8wTAYIKwYBBQUHMAKGQGh0
# dHA6Ly9zZWN1cmUuZ2xvYmFsc2lnbi5jb20vY2FjZXJ0L2dzZ2NjcjQ1ZXZjb2Rl
# c2lnbmNhMjAyMC5jcnQwPwYIKwYBBQUHMAGGM2h0dHA6Ly9vY3NwLmdsb2JhbHNp
# Z24uY29tL2dzZ2NjcjQ1ZXZjb2Rlc2lnbmNhMjAyMDBVBgNVHSAETjBMMEEGCSsG
# AQQBoDIBAjA0MDIGCCsGAQUFBwIBFiZodHRwczovL3d3dy5nbG9iYWxzaWduLmNv
# bS9yZXBvc2l0b3J5LzAHBgVngQwBAzAJBgNVHRMEAjAAMEcGA1UdHwRAMD4wPKA6
# oDiGNmh0dHA6Ly9jcmwuZ2xvYmFsc2lnbi5jb20vZ3NnY2NyNDVldmNvZGVzaWdu
# Y2EyMDIwLmNybDAZBgNVHREEEjAQgQ5oZWxsb0B4cGlwZS5pbzATBgNVHSUEDDAK
# BggrBgEFBQcDAzAfBgNVHSMEGDAWgBQlndD8WQmGY8Xs87ETO1ccA5I2ETAdBgNV
# HQ4EFgQUExPZB7kehoomckVUJGXvf1AMA0AwDQYJKoZIhvcNAQELBQADggIBAL+V
# jBmMfDd6LMJHuW9oa1kC7On8IF16JqHBTuJaU+ASOsVR8KtB873y3HaPtG+r/qDo
# q+XP/mOx7iNKdRK5U7MiMUR8tXxyatUbGcDRR3e9U8IwvB22L8EX48687tC1D3X7
# +EvxSWuXlw79MSNc4wUgUL9Fh0AK4yP8nrEI7TzHtT3N6yT9PdYm+452IqaxZ3Xr
# 8zTzxYDeJD/BmsPYxEt5AJd3HkFNX2EEncW1TktO/1xliX0t7Wz4C1bLbWu2Jru6
# MOAfVs+TtO4HbcNh+bt5YdPm09mftYOaKyPMeGXX+5L5QkCBqXAZ4+/uf5TgetPg
# +dyf6iA5qmYuZwl5KZVKGeF7zqC642nnGiYTyBenIE7kO29qQ4TmBQ6VKyQDHnls
# uL3sIkCAsk3Hit1pxkjzgy5INbFFWzL2vxGjBh6hyFM+FqvI3d42s233WFz6Fofl
# Rmnoqdigpvx+1FmtTkMLEr0XHck36aLHDKMBxxXkNQXpCiaQ+U7L9MfZciUci1GN
# 9ry5Z2QMpeJH+2xxfQroiwfx5W/g7zIXaUUEgKP+TLzZOk9oR1PxTFMUyAeYRKT3
# yJj9aWRm/xew+MQLkVjBdkwaMbG5zIeVZUBSeNzBcgraZOCI2goMOaJ+CBonHIKn
# UGncbj3xQI/CaIMIKhzgJ4+4+4XgB/H5/7Sa6aSbMYIhDzCCIQsCAQEwbDBcMQsw
# CQYDVQQGEwJCRTEZMBcGA1UEChMQR2xvYmFsU2lnbiBudi1zYTEyMDAGA1UEAxMp
# R2xvYmFsU2lnbiBHQ0MgUjQ1IEVWIENvZGVTaWduaW5nIENBIDIwMjACDFa1eYVL
# I+YUH9B6wTANBglghkgBZQMEAgEFAKCBhDAYBgorBgEEAYI3AgEMMQowCKACgACh
# AoAAMBkGCSqGSIb3DQEJAzEMBgorBgEEAYI3AgEEMBwGCisGAQQBgjcCAQsxDjAM
# BgorBgEEAYI3AgEVMC8GCSqGSIb3DQEJBDEiBCCy8MtBRZOxiay+QP1OIEQwDas7
# XM2HBcqNNkBIo1INvjANBgkqhkiG9w0BAQEFAASCAgAxhEPs7BML28gXvSivx7bR
# 1h6OelOuChOb/AbgGBqLP/IJK52BHv/ff00IWB05MScMlJeH5taZh/ZtDmZI85gt
# AAr0U3P/Q6T7pLB23KHg75Jz5ZlVkBxQBIMarGenUaeDfIdumcA4B6UZjhNJagGP
# wPyPPt/JB7hSdH5xuSKz+fc8FX9swMaLUlCEi7xRCCu06rAbGirGUWe1CjJSebxw
# iD/b28j+r+20ZlB3DxZ+mpIcegdjqdXa8ZfS6QuOy2xgqCnIgVO2DE+Y4UjhT8dp
# yc4oEewJDdYkN2S8zAZosnFPDgd2FXka7xyMqMobrE+u2whwcxSoFPp4J0GYPkzg
# 1bfaUKY5DgKtOWaOfp0ziHAdEp94zdRqCiFJlY3a62zlpwRbmk27lQxmzKjgX9j7
# QG/hSFXYgm5OoN3teSjNBdgDuzXy7MXNg7MoUzosG5VetjQU7Jo/YVcMd0htR9mE
# MWOcXpyfhcMP9w4NxpgW6VZceyghTQ6HTfXXa73lPfvy+HHwVfPkRxhQ/Ufuk2jL
# 7fMxyumAx4qq9cgGWxN4jeXOjXOlRts/dv+ZqjVEKks0W3iXee0meZtjlk8EzSbx
# 6OVEKp7EWTFdJSp1N6GTqUiQkXVIDgX/ktvvPsivK43RZXB3YGJAAc0P27b0Znd/
# vLM1onEoEeYA2OX6W7L8caGCHe0wgh3pBgorBgEEAYI3AwMBMYId2TCCHdUGCSqG
# SIb3DQEHAqCCHcYwgh3CAgEDMQ0wCwYJYIZIAWUDBAICMIHkBgsqhkiG9w0BCRAB
# BKCB1ASB0TCBzgIBAQYLKwYBBAGgMgIDAgIwMTANBglghkgBZQMEAgEFAAQgYwR9
# P4d++KQWAHzSIUN7pLAFJy/mrnZU/nDv3QjSnt0CFAOUemvy5s68q5ueIq3AKmYD
# jrzGGA8yMDI3MDEwMjEyMzcxMFowAwIBAaBdpFswWTELMAkGA1UEBhMCQkUxGTAX
# BgNVBAoTEEdsb2JhbFNpZ24gbnYtc2ExLzAtBgNVBAMTJkdsb2JhbHNpZ24gUjQ1
# IFRTQSBmb3IgQ29kZVNpZ24gMjAyNjEwoIIZYDCCBoowggRyoAMCAQICEQCG3WZY
# VapKdTc/RsEbxjZ6MA0GCSqGSIb3DQEBDAUAMF4xCzAJBgNVBAYTAkJFMRkwFwYD
# VQQKExBHbG9iYWxTaWduIG52LXNhMTQwMgYDVQQDEytHbG9iYWxTaWduIE9mZmxp
# bmUgUjQ1IFRpbWVzdGFtcGluZyBDQSAyMDI1MB4XDTI2MTAyMjA5MjcyOFoXDTM4
# MDExNzAwMDAwMFowWTELMAkGA1UEBhMCQkUxGTAXBgNVBAoTEEdsb2JhbFNpZ24g
# bnYtc2ExLzAtBgNVBAMTJkdsb2JhbHNpZ24gUjQ1IFRTQSBmb3IgQ29kZVNpZ24g
# MjAyNjEwMIIBojANBgkqhkiG9w0BAQEFAAOCAY8AMIIBigKCAYEAnzxR4hEuuWea
# yFGzH7ZDmwRdjQ1VkhYFJXVeIAi9+DGsm1N4F9dR34F5jkzEn+7o+51f7Zg+VzjY
# PDPxlOf4m119VqMBXl1pj9CqIPLbKpXtSxKfFJvSP33LCEJx9C/Rh5rOfff2gMem
# 7nxvM+bJUHQaILt3cfIDOUg6zAWjaqBExixi9hoY51N4UrA075kDc1ZXRYqbCAZP
# D47Yan5IRbWBkHBfvUGt+RbHdwhM0yhcvl0Z+y+xhxwr00BK0RznccOZuAAdq5dv
# q/W88S5Sh2vPBNW+T0q0yK8H5WOGl6oVooftWZ0T9lfN30BR9ZGwxo4YRGvNFVv9
# Ydhy4XF8lnxZUUJNPfwfMAvVGRMAkXoSS22gnwH9cvyqjktgKOnA3zxORDcVyJui
# jUV0z4BtQldkwWxIX5JinrXbi2j4trRBv/ufqjHJ7nDQDiWEwUOAOpXHVVwEGymQ
# 93GGtR9dd2m1HbBsGiiZvLS4Z610+Br1MDW2tzbn0KKJiH5p2/zXAgMBAAGjggHG
# MIIBwjAOBgNVHQ8BAf8EBAMCB4AwFgYDVR0lAQH/BAwwCgYIKwYBBQUHAwgwDAYD
# VR0TAQH/BAIwADAdBgNVHQ4EFgQUjKas7hRqwXIt8ksnBmrcLsJeR8YwHwYDVR0j
# BBgwFoAUdwI7ATEPHnR3w0jIwwdjVYilO6IwgaUGCCsGAQUFBwEBBIGYMIGVMEIG
# CCsGAQUFBzABhjZodHRwOi8vb2NzcC5nbG9iYWxzaWduLmNvbS9nc29mZmxpbmVy
# NDV0aW1lc3RhbXBjYTIwMjUwTwYIKwYBBQUHMAKGQ2h0dHA6Ly9zZWN1cmUuZ2xv
# YmFsc2lnbi5jb20vY2FjZXJ0L2dzb2ZmbGluZXI0NXRpbWVzdGFtcGNhMjAyNS5j
# cnQwSgYDVR0fBEMwQTA/oD2gO4Y5aHR0cDovL2NybC5nbG9iYWxzaWduLmNvbS9n
# c29mZmxpbmVyNDV0aW1lc3RhbXBjYTIwMjUuY3JsMFYGA1UdIARPME0wCAYGZ4EM
# AQQCMEEGCSsGAQQBoDIBHjA0MDIGCCsGAQUFBwIBFiZodHRwczovL3d3dy5nbG9i
# YWxzaWduLmNvbS9yZXBvc2l0b3J5LzANBgkqhkiG9w0BAQwFAAOCAgEAQ/txxdv/
# du0QHu0mMnFYNTaerOzX+hhGFSRNDgtuiIkvwbqg/oHToAISkfl8eNVnn4gUkIjC
# 4t+Wq57hkauVAKPblCbcJO4hHfTb38c9bEwijNB3rhIIx9FiOsI7axrIRzQvJSqs
# /+6v6mUfB02aChl7zGkoB1F0kPvQGVEQP5yHywIQf2vfL9f8Nl4wlFY1AguaaM9H
# lI9qnjCsc/YeF2VtHB7t+Mjg3iymS68a+ne5p9tnKFbih1SuFJKxTinDaGfiVAKV
# 2qO7gSEcNDBe/eenMkQnBz59ZI1VUNRU+KgyHPBFfdgv5ieKQHpDr+HKOkSxPQBO
# st7Y7xk8bhuoRDmxO+di5dwyzgtNlDeABDsXF7AI3C5jueF6V3cneCNxDYaHt+4R
# Vo26yAv89zjGwwStKV0e5M8P2JaHAocuL80f6lMBoIUQLaDnlXXx0yvIZBjs5tbE
# zO8G/NdkstwX+JPhzMwYX376hcPKXtyGX43AIgsRWXejiZwgbaKVn73g5V/2zdl1
# kmLgvhhcwBGtIwN6QtVi2K8mdw9SwSfOrglS4Bl2hjw6CXAFkfURg5OxhYj2oBV+
# dFGRVHHwXs9wNpCvK6XI1rYu1MQzNByklZbee7KocNB0NZFR53qkcw78+QZxJU/u
# b5sT3asYQfrHX3sNFAZnjox2vQUrqsseqgwwggagMIIEiKADAgECAhEAg9qGN7ef
# DIQMlHuEClJ4HzANBgkqhkiG9w0BAQwFADBTMQswCQYDVQQGEwJCRTEZMBcGA1UE
# ChMQR2xvYmFsU2lnbiBudi1zYTEpMCcGA1UEAxMgR2xvYmFsU2lnbiBUaW1lc3Rh
# bXBpbmcgUm9vdCBSNDUwHhcNMjUwNzE2MDMwNTA0WhcNNDEwNzE2MDAwMDAwWjBe
# MQswCQYDVQQGEwJCRTEZMBcGA1UEChMQR2xvYmFsU2lnbiBudi1zYTE0MDIGA1UE
# AxMrR2xvYmFsU2lnbiBPZmZsaW5lIFI0NSBUaW1lc3RhbXBpbmcgQ0EgMjAyNTCC
# AiIwDQYJKoZIhvcNAQEBBQADggIPADCCAgoCggIBAKR3FvjtfYvi3QKGRWM0vuV/
# lmL51qBalwH4q9Ycp4VE3R+EVtQ2/sjpq0Nu+Y5bEOm86Gd5zdAjJ3GV+BNEIaae
# kL8du/n5aX83jEGnA+1XIllIhd0y4ru8E9mwQkhDVJ94XxjBuDyb2BbzuaOAwNYj
# bx4RuKEs3LaHaCX2+HPBI1WoQsPzS4swd62vjVntoGQUmmSq2jMRbeu+sqse0XEJ
# 42xeEdDixqL7Gbdt71OvQOQXaD8XQPc7vazPqkwbDw1VCXsWMBFVNBmOwSeZlFlp
# 4sgDx1tFr+AM5ObeyNF1CIwN/tjhpK9HVQV1QQ8hHhgVa2FxHYX1S8LoehwRiRXS
# KxGOSqBpaaE/uAQUHuFwh+bL9eVKPjO9lSlozwORMd53xSQuD+RVtUkeqJQkmiK7
# Z2c3Ps4JqUsog/hnBNrnUEUB2w4u+Hp14Gs5NPpLaR2dWfKE70mkiERKL10i2x9y
# gvLhSJF7nJe1zx+2RiK5hfXheM7qKORSFJ7L1etJC6hQ8z5PlGy5oGQ1Aj5RRQQX
# oWmjb4sRMpsfTjdil3r/jHyujmQoahm6zgtsL7wBR8ipU2W1R3ajYrtLuWtk9QvX
# Uk0Z8tf4cS8HMS/QVj80C8IbIsl6lMzO7g9JQ/fj2DGsVGIKFUsam+MbzwolaizW
# myPlrYxM2H0ND/urQUxbAgMBAAGjggFiMIIBXjAOBgNVHQ8BAf8EBAMCAYYwEwYD
# VR0lBAwwCgYIKwYBBQUHAwgwEgYDVR0TAQH/BAgwBgEB/wIBADAdBgNVHQ4EFgQU
# dwI7ATEPHnR3w0jIwwdjVYilO6IwHwYDVR0jBBgwFoAURrIcd+F7FfClOaFw3tHE
# Luptst4wgY4GCCsGAQUFBwEBBIGBMH8wNwYIKwYBBQUHMAGGK2h0dHA6Ly9vY3Nw
# Lmdsb2JhbHNpZ24uY29tL3RpbWVzdGFtcHJvb3RyNDUwRAYIKwYBBQUHMAKGOGh0
# dHA6Ly9zZWN1cmUuZ2xvYmFsc2lnbi5jb20vY2FjZXJ0L3RpbWVzdGFtcHJvb3Ry
# NDUuY3J0MD8GA1UdHwQ4MDYwNKAyoDCGLmh0dHA6Ly9jcmwuZ2xvYmFsc2lnbi5j
# b20vdGltZXN0YW1wcm9vdHI0NS5jcmwwEQYDVR0gBAowCDAGBgRVHSAAMA0GCSqG
# SIb3DQEBDAUAA4ICAQAyo+5+0W7kZjGWWF6pTD0SaEel9Z//6rlxi1XzqRaEfWGt
# OS/eMNMsAY3pchhn/pwAfgmRUO4FDndmtm6X6VvF8OQKzPmIzxH/ALQuBOmK9dOV
# NWDY5U0hEaFiSnNYZEjeZuHabGLXhcpMxUFcF+dIWCh98melXLuh2tBAOaH8y6Yt
# oyto20Qwl2xTS4uZjtcSkXQdgMwBdH+QtNG+B93ebAjgfJ407wMGkzBhDHk5C1jO
# GfWPt1DrTqaNULsV2w6V1ZC162htuYi9Vbb48RAMuOd+J1CDQfcITkYnCSUky22u
# nzitn/9UBlhHXsFixwMxPjeaB9EKDUQC6SeSYyH3iJ7zvrEHQYnZz7iyifeR04+1
# 8jLyYRWY7WxyRpRFseFICnLjSiwy11gC38EAzdg3st5E33eMsOJ0HZNT3LSyytxe
# C9p5y7/eATJKWPkX5ed6DhDeMk77cAmD/lQ7ma5LXOzWnKE1cWZyhpL/GtWpHJHT
# sEGQvovAMtVcszAF/02+Pq93OuQe3KQLatzqFIo11CYL2cXIuk1+/LJi9k2MtrVp
# /vBuJK5178thC0dl2JyhDkuDFZq0grIzOZ8Uq4IRNdFQ10GxH2vd5YYpHxaCLiDS
# s1gy6r7vGbnJsRLn8aR4zZ50VV1/2b+SkKvKbvzEKDs+gwu+J+fjuW0sL0+bIDCC
# BqMwggSLoAMCAQICEHhKqoFzZpyQCVTkIclH68AwDQYJKoZIhvcNAQEMBQAwTDEg
# MB4GA1UECxMXR2xvYmFsU2lnbiBSb290IENBIC0gUjYxEzARBgNVBAoTCkdsb2Jh
# bFNpZ24xEzARBgNVBAMTCkdsb2JhbFNpZ24wHhcNMjAxMjA5MDAwMDAwWhcNMzQx
# MjEwMDAwMDAwWjBTMQswCQYDVQQGEwJCRTEZMBcGA1UEChMQR2xvYmFsU2lnbiBu
# di1zYTEpMCcGA1UEAxMgR2xvYmFsU2lnbiBUaW1lc3RhbXBpbmcgUm9vdCBSNDUw
# ggIiMA0GCSqGSIb3DQEBAQUAA4ICDwAwggIKAoICAQC6dDPsJ9wSOCEbxdNhKNZa
# vE/fi8yRhEMkV7xkIbw7HB89T4ytB7fzxdcC6REUgpqqtJRyO3ENGu9oa4V5jq9m
# 6liYDbrBfHnS/82zbzFF0AV0BAByaid+uDc/Oojtl4P1qzVND59ZO/Uv31nFfKUy
# dmCWyO3u+AR+GVFyqL9EQXq8ex47AJu8uuCWv5D+jZvDcosAEvggOmA498HMhYr7
# h3kuoSsg5sughZEjtsQoB1Qo3uwQMU+K8s0UHx7dVRzqKDFM+SFqqM3zlmf6AUGb
# zQ8LaH+73vFD6hflsNxwIrNpNll0a8bliSp85QuBXas/j7jRdnLzfKKp4pdBv8yM
# Rf5hyfZsBwsABOgVI0+CKi3278P6ETZIodH9ejk6NF2jLA6bd1AgNEDdsQMxrV/p
# YodzlgNh95Sw2VxsT+cUxeHxew0jnM1wjB1q3kotiyq720IUBQeq+xTcMdP2H2zL
# vmhmRHBNbRf5cesFc46RknXraFwe9kRhGCli3RdmiOwouklv2z53/rkxH3UcGKKm
# R73Y7kiFO/2z4g8/KpjGmvqCb7GlpYYdWjr6pGx0D3dSYWp/hyneOZuL7rNFYDAk
# lxUSKoUwkyaslqYt6HBtC6kyrSybKAp2QvJVYVGYlN7t9sUXbzwVELAOrbDexRb0
# ZdHML1pWCM+ZxPBVkcIseQIDAQABo4IBeDCCAXQwDgYDVR0PAQH/BAQDAgGGMBMG
# A1UdJQQMMAoGCCsGAQUFBwMIMA8GA1UdEwEB/wQFMAMBAf8wHQYDVR0OBBYEFEay
# HHfhexXwpTmhcN7RxC7qbbLeMB8GA1UdIwQYMBaAFK5sBaOTE+Ki5+LXHNbH8H/I
# Z1OgMHsGCCsGAQUFBwEBBG8wbTAuBggrBgEFBQcwAYYiaHR0cDovL29jc3AyLmds
# b2JhbHNpZ24uY29tL3Jvb3RyNjA7BggrBgEFBQcwAoYvaHR0cDovL3NlY3VyZS5n
# bG9iYWxzaWduLmNvbS9jYWNlcnQvcm9vdC1yNi5jcnQwNgYDVR0fBC8wLTAroCmg
# J4YlaHR0cDovL2NybC5nbG9iYWxzaWduLmNvbS9yb290LXI2LmNybDBHBgNVHSAE
# QDA+MDwGBFUdIAAwNDAyBggrBgEFBQcCARYmaHR0cHM6Ly93d3cuZ2xvYmFsc2ln
# bi5jb20vcmVwb3NpdG9yeS8wDQYJKoZIhvcNAQEMBQADggIBAItIujZXPHLF2nX5
# 7zL1hr3cEijjiC5PNl8mmewPASEQlpI4xnBrbfOu1A69Je+Gf+KJjZWlfilEA02q
# mKjxt9zqKWMh3O3NiArLEGlheSlCDCO86cXvUh4vMzfVT2Z6ZqlHVDOx3Rby2GRx
# ozGU5W/2TUvihGzQySVnT8hL0M5LBdY9+31B+oqxwCHgfgiw2WQr+eryxwr0zy4M
# NGDubLuS8D/xe1ISaHdZgfUcLqQ6jDkDDe3lzK9mSHlj1Um4/0vSJU9ITpM7k3ew
# mkhstqAds3SeX70iBDt8Nw2FtcOau92cWgONtA2fTHY01YWtRXu1n7suibusyL+S
# Y0jGP8oXqg28ABFfi+jjQ4SKQzTN/TvAonvbH7hnyIwV3j+mf8co76Fvb7JBzwIi
# 6wH4S8jSdm8l317aaGg9e0QEwkFuSTunmFYE7dEmKwSU2+TtZo49gJ2kpFV5UF7j
# +BofwBZvkBU8iqZIoQx7uirgsamHBUab7SVVPTdpmO1GmZiFRwoeYtv9nOXBQ0KO
# vc9v9oyR/YLkn+yt45VVBfNJL2009/9n7plAu9OagEJA2iOJYB+DcZK16ebKCvnd
# x2yyWEGcZo2bKm8fb1cEQ1yDXTtpnN45+oRNNfN7G22L8W8DwSlS4pS/e1SL30B6
# C3ACdz8viAcCAHXSr8bWIjIZozvoMIIFgzCCA2ugAwIBAgIORea7A4Mzw4VlSOb/
# RVEwDQYJKoZIhvcNAQEMBQAwTDEgMB4GA1UECxMXR2xvYmFsU2lnbiBSb290IENB
# IC0gUjYxEzARBgNVBAoTCkdsb2JhbFNpZ24xEzARBgNVBAMTCkdsb2JhbFNpZ24w
# HhcNMTQxMjEwMDAwMDAwWhcNMzQxMjEwMDAwMDAwWjBMMSAwHgYDVQQLExdHbG9i
# YWxTaWduIFJvb3QgQ0EgLSBSNjETMBEGA1UEChMKR2xvYmFsU2lnbjETMBEGA1UE
# AxMKR2xvYmFsU2lnbjCCAiIwDQYJKoZIhvcNAQEBBQADggIPADCCAgoCggIBAJUH
# 6HPKZvnsFMp7PPcNCPG0RQssgrRIxutbPK6DuEGSMxSkb3/pKszGsIhrxbaJ0cay
# /xTOURQh7ErdG1rG1ofuTToVBu1kZguSgMpE3nOUTvOniX9PeGMIyBJQbUJmL025
# eShNUhqKGoC3GYEOfsSKvGRMIRxDaNc9PIrFsmbVkJq3MQbFvuJtMgamHvm566qj
# uL++gmNQ0PAYid/kD3n16qIfKtJwLnvnvJO7bVPiSHyMEAc4/2ayd2F+4OqMPKq0
# pPbzlUoSB239jLKJz9CgYXfIWHSw1CM69106yqLbnQneXUQtkPGBzVeS+n68UARj
# NN9rkxi+azayOeSsJDa38O+2HBNXk7besvjihbdzorg1qkXy4J02oW9UivFyVm4u
# iMVRQkQVlO6jxTiWm05OWgtH8wY2SXcwvHE35absIQh1/OZhFj931dmRl4QKbNQC
# TXTAFO39OfuD8l4UoQSwC+n+7o/hbguyCLNhZglqsQY6ZZZZwPA1/cnaKI0aEYdw
# gQqomnUdnjqGBQCe24DWJfncBZ4nWUx2OVvq+aWh2IMP0f/fMBH5hc8zSPXKbWQU
# LHpYT9NLCEnFlWQaYw55PfWzjMpYrZxCRXluDocZXFSxZba/jJvcE+kNb7gu3Gdu
# yYsRtYQUigAZcIN5kZeR1BonvzceMgfYFGM8KEyvAgMBAAGjYzBhMA4GA1UdDwEB
# /wQEAwIBBjAPBgNVHRMBAf8EBTADAQH/MB0GA1UdDgQWBBSubAWjkxPioufi1xzW
# x/B/yGdToDAfBgNVHSMEGDAWgBSubAWjkxPioufi1xzWx/B/yGdToDANBgkqhkiG
# 9w0BAQwFAAOCAgEAgyXt6NH9lVLNnsAEoJFp5lzQhN7craJP6Ed41mWYqVuoPId8
# AorRbrcWc+ZfwFSY1XS+wc3iEZGtIxg93eFyRJa0lV7Ae46ZeBZDE1ZXs6KzO7V3
# 3EByrKPrmzU+sQghoefEQzd5Mr6155wsTLxDKZmOMNOsIeDjHfrYBzN2VAAiKrlN
# IC5waNrlU/yDXNOd8v9EDERm8tLjvUYAGm0CuiVdjaExUd1URhxN25mW7xocBFym
# Fe944Hn+Xds+qkxV/ZoVqW/hpvvfcDDpw+5CRu3CkwWJ+n1jez/QcYF8AOiYrg54
# NMMl+68KnyBr3TsTjxKM4kEaSHpzoHdpx7Zcf4LIHv5YGygrqGytXm3ABdJ7t+uA
# /iU3/gKbaKxCXcPu9czc8FB10jZpnOZ7BN9uBmm23goJSFmH63sUYHpkqmlD75HH
# TOwY3WzvUy2MmeFe8nI+z1TIvWfspA9MRf/TuTAjB0yPEL+GltmZWrSZVxykzLsV
# iVO6LAUP5MSeGbEYNNVMnbrt9x+vJJUEeKgDu+6B5dpffItKoZB0JaezPkvILFa9
# x8jvOOJckvB595yEunQtYQEgfn7R8k8HWV+LLUNS60YMlOH1Zkd5d9VUWx+tJDfL
# RVpOoERIyNiwmcUVhAn21klJwGW45hpxbqCo8YLoRT5s1gLXCmeDBVrJpBAxggNh
# MIIDXQIBATBzMF4xCzAJBgNVBAYTAkJFMRkwFwYDVQQKExBHbG9iYWxTaWduIG52
# LXNhMTQwMgYDVQQDEytHbG9iYWxTaWduIE9mZmxpbmUgUjQ1IFRpbWVzdGFtcGlu
# ZyBDQSAyMDI1AhEAht1mWFWqSnU3P0bBG8Y2ejALBglghkgBZQMEAgKgggFBMBoG
# CSqGSIb3DQEJAzENBgsqhkiG9w0BCRABBDArBgkqhkiG9w0BCTQxHjAcMAsGCWCG
# SAFlAwQCAqENBgkqhkiG9w0BAQwFADA/BgkqhkiG9w0BCQQxMgQw0FU7vwXNBfrW
# uemZHppt5hKk7BEqRrPewZ9Kq7wuTpBFhvIFfOy91sR/lq+l+HIcMIG0BgsqhkiG
# 9w0BCRACLzGBpDCBoTCBnjCBmwQgoIQx7+3PL/KLMLy/o1FV2EQ14zBuNDI9Fo1g
# qvPDQhQwdzBipGAwXjELMAkGA1UEBhMCQkUxGTAXBgNVBAoTEEdsb2JhbFNpZ24g
# bnYtc2ExNDAyBgNVBAMTK0dsb2JhbFNpZ24gT2ZmbGluZSBSNDUgVGltZXN0YW1w
# aW5nIENBIDIwMjUCEQCG3WZYVapKdTc/RsEbxjZ6MA0GCSqGSIb3DQEBDAUABIIB
# gJ3hOIhZcga/t7AEM9UcfrRhq0xRwJNs9cKaNfYAla5SHa26U83yqdIsWG1JEZlU
# BCIF5y4hLJObIUaFzE5OVr7ZqpUmRqN9Rv7GfYm1kjYIMyPoF9qGtoZQ0GjomdC4
# 3KOkT8NMdbIHcgJgRAGzNivY9sf09ErgSodd7rzZcExyQ0EPm9RCLfAj1Hrq3WKt
# mailTLMTh9ChoHL7P2SzN2NfEqhasCwgnBS+ORoTPCjzXpmIAVJMBCNTztBn5Tvo
# /aw5c3w2eN4F2nr06t9rTmGFaQgMIXYL/1TfuUUvcA1DV96lYVOVuQ0P36CZjCIt
# fJerz+OrXkz9UezzuYeY13vfKuRTRFA7GKHEEB+YMziBWXa6wxa6G/nzRxKZB7ns
# JovRAl9O0Fmo3/Y4eqbwcIAuJZnForI9vwKdLEGpZbA4d246rFenCaUGGDG0kWiu
# +gplp9cwX4ZyJLSUIZuiknZoqd9u2lJmN+ha/ZcWIPJWCzN6IcLvYF2P5SRpB4f3
# eA==
# SIG # End signature block
