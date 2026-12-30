# Run on a build workstation with WebView2 and the x64 VC runtime installed.
param([ValidatePattern('^[a-zA-Z0-9_-]+$')][string]$ReleaseFolder)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$dest = Join-Path $root 'release/windows'
if ($ReleaseFolder) { $dest = Join-Path $dest $ReleaseFolder }
$setup = Join-Path $dest 'GovCare-EHR-V61-Setup-x64.exe'
$checksum = (Get-Content -LiteralPath "$setup.sha256" -Raw).Split(' ')[0]
if ((Get-FileHash -LiteralPath $setup).Hash -ne $checksum) { throw 'Unexpected installer checksum.' }
$temp = [IO.Path]::GetFullPath((Join-Path $env:LOCALAPPDATA 'Temp'))
$dir = Join-Path $temp ('GovCare Test ' + [guid]::NewGuid().ToString('N').Substring(0,12))
if (Test-Path -LiteralPath $dir) { throw 'Test folder already exists.' }
$log = "$dir-install.log"
Write-Host "Testing $checksum in $dir"
$options = @('/VERYSILENT','/SUPPRESSMSGBOXES','/NORESTART','/NOICONS','/VerifyOnly=1',('/DIR="'+$dir+'"'),('/LOG="'+$log+'"'))
$run = Start-Process -FilePath $setup -ArgumentList $options -WindowStyle Hidden -PassThru
if (!$run.WaitForExit(480000) -or $run.ExitCode -ne 0) { throw "Installation failed. See $log" }
foreach ($file in 'GovCare-EHR.exe','python/python.exe','server.jar','java/bin/java.exe','postgres/bin/initdb.exe','postgres/bin/psql.exe','postgres/bin/pg_ctl.exe','setup/V62__local_setup.sql') {
    if (!(Test-Path -LiteralPath (Join-Path $dir $file))) { throw "Missing file: $file" }
}
if ((Get-ChildItem -LiteralPath $dir -Recurse -Force -File -Filter '.env') -or
    (Test-Path "$dir/verification-data") -or (Test-Path "$dir/postgres/data") -or
    (Test-Path "$dir/ml-training/data")) { throw 'Unexpected configuration or data files in installer.' }
foreach ($phase in 'First start','Restart') {
    $test = Start-Process -FilePath "$dir/GovCare-EHR.exe" -ArgumentList '--verify-install' -WindowStyle Hidden -PassThru
    if (!$test.WaitForExit(480000) -or $test.ExitCode -ne 0) { throw "$phase failed. Inspect $dir and its verification-data logs." }
    if (!(Test-Path "$dir/verification-data/postgres/PG_VERSION") -or
        (Test-Path "$dir/verification-data/postgres/postmaster.pid") -or
        (Test-Path "$dir/verification-data/init-password.tmp")) { throw "$phase did not finish cleanly." }
    Write-Host "$phase passed. Bed allocation verified. Local services stopped."
}
# Clean only this run's disposable test installation, never the real user profile.
$verified = (Resolve-Path -LiteralPath $dir).Path
if ($verified -eq $dir -and (Split-Path -Parent $verified) -eq $temp -and
    (Split-Path -Leaf $verified) -match '^GovCare Test [a-f0-9]{12}$' -and
    !((Get-Item -LiteralPath $verified).Attributes -band [IO.FileAttributes]::ReparsePoint)) {
    Remove-Item -LiteralPath $verified -Recurse -Force
    Remove-Item -LiteralPath $log -Force
}
