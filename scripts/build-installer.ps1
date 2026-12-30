param([ValidatePattern('^[a-zA-Z0-9_-]+$')][string]$ReleaseFolder)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$work = Join-Path $root 'build/installer'
$dest = Join-Path $root 'release/windows'
if ($ReleaseFolder) { $dest = Join-Path $dest $ReleaseFolder }
$payload = Join-Path $work 'payload'
$pg = if ($env:GOVCARE_PG_HOME) { $env:GOVCARE_PG_HOME } else { 'C:\Program Files\PostgreSQL\18' }
$python = Join-Path $root 'ML_Server\.venv\Scripts\python.exe'
$setup = Join-Path $dest 'GovCare-EHR-V61-Setup-x64.exe'
New-Item -ItemType Directory -Force -Path $work,$dest | Out-Null

function Get-SetupComponent([string]$Name, [string]$Uri, [string]$Hash) {
    $target = Join-Path $work $Name
    if (!(Test-Path -LiteralPath $target)) {
        & curl.exe -fLsS --retry 2 -o "$target.part" $Uri
        if ($LASTEXITCODE) { throw "Cannot download $Name" }
        Move-Item -LiteralPath "$target.part" -Destination $target
    }
    if ($Hash) {
        if ((Get-FileHash -LiteralPath $target).Hash -ne $Hash) { throw "Checksum mismatch for $Name" }
    } else {
        $signature = Get-AuthenticodeSignature -LiteralPath $target
        if ($signature.Status -ne 'Valid' -or $signature.SignerCertificate.Subject -notmatch '^CN=Microsoft Corporation,') {
            throw "Microsoft signature missing or invalid for $Name"
        }
    }
}

Push-Location $root
try {
    Get-SetupComponent 'java.zip' 'https://cdn.azul.com/zulu/bin/zulu21.54.201-ca-jre21.0.13.1-win_x64.zip' '888995F738298E22C34C3E4BF72230573360E4B63A19455EC76C0BF59235A972'
    Get-SetupComponent 'python.zip' 'https://www.python.org/ftp/python/3.12.10/python-3.12.10-embed-amd64.zip' '4ACBED6DD1C744B0376E3B1CF57CE906F9DC9E95E68824584C8099A63025A3C3'
    Get-SetupComponent 'waitress.zip' 'https://files.pythonhosted.org/packages/8d/57/a27182528c90ef38d82b636a11f606b0cbb0e17588ed205435f8affe3368/waitress-3.0.2-py3-none-any.whl' 'C56D67FD6E87C2EE598B76ABDD4E96CFAD1F24CACDEA5078D382B1F9D7B5ED2E'
    Get-SetupComponent 'inno.zip' 'https://api.nuget.org/v3-flatcontainer/tools.innosetup/6.7.3/tools.innosetup.6.7.3.nupkg' 'F780898E402FF80612CC8D9FCB8C6E02932BD1CB4C900FFDAA31F9341CFB49F4'
    Get-SetupComponent 'VC_redist.x64.exe' 'https://aka.ms/vs/17/release/vc_redist.x64.exe'
    Get-SetupComponent 'WebView2Setup.exe' 'https://go.microsoft.com/fwlink/p/?LinkId=2124703'
    Expand-Archive -LiteralPath "$work/inno.zip" -DestinationPath "$work/inno" -Force
    & "$root/scripts/build-windows.ps1" -Standalone
    & mvn.cmd -B -f spring-api/pom.xml "-Dgovcare.build.directory=target-windows" -DskipTests clean package
    if ($LASTEXITCODE) { throw 'Spring packaging failed.' }
    & $python desktop/windows/stage.py
    if ($LASTEXITCODE) { throw 'Runtime staging failed.' }
    & "$payload/python/python.exe" -B -c "import waitress; from renal_service.inference import registry; assert all(i['status'] != 'NOT_AVAILABLE' for i in registry())"
    if ($LASTEXITCODE) { throw 'Packaged ML registry validation failed.' }
    foreach ($name in 'initdb.exe','pg_ctl.exe','psql.exe','postgres.exe') {
        if (!(Test-Path -LiteralPath "$pg/bin/$name")) { throw "PostgreSQL file missing: $name" }
    }
    & "$work/inno/tools/ISCC.exe" /Q "/O$dest" "/DPgHome=$pg" desktop\windows\GovCare.iss
    if ($LASTEXITCODE) { throw 'Inno Setup compilation failed.' }
    Copy-Item -LiteralPath "$root/desktop/windows/INSTALL.txt" -Destination $dest -Force
    (Get-FileHash -LiteralPath $setup).Hash + '  ' + (Split-Path -Leaf $setup) | Set-Content -Encoding ASCII -LiteralPath "$setup.sha256"
    Write-Host "Full Windows installer: $setup"
} finally { Pop-Location }
