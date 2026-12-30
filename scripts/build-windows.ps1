param(
    [string]$ApiUrl = 'http://127.0.0.1:4002',
    [switch]$Standalone
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$work = Join-Path $root 'build/windows'
$release = Join-Path $root 'release/windows'
$source = @("$root\desktop\windows\GovCare.cs")
if ($Standalone) {
    $ApiUrl = 'http://127.0.0.1:17402'
    $release = Join-Path $work 'standalone'
    $source += @('/define:STANDALONE','/reference:System.Security.dll','/reference:System.Web.Extensions.dll',"$root\desktop\windows\LocalServer.cs")
}
$compiler = Join-Path $env:WINDIR 'Microsoft.NET/Framework64/v4.0.30319/csc.exe'
$sdkVersion = '1.0.4402.50'
$sdkHash = 'CE932A5FC2E49A050839434EEC3D31F8FF0B7CB8E2FFCC79CB541B256F4B1F2B'
$sdkPackage = Join-Path $work "webview2-$sdkVersion.zip"
$sdk = Join-Path $work "sdk-$sdkVersion"
$exe = Join-Path $work 'GovCare-EHR.exe'
$web = Join-Path $work 'web'
$bundle = Join-Path $work 'web.zip'
$icon = Join-Path $work 'GovCare.ico'
$endpoint = [Uri]$ApiUrl
if (!$endpoint.IsAbsoluteUri -or !$endpoint.Host -or $endpoint.UserInfo -or $endpoint.PathAndQuery -ne '/' -or $endpoint.Fragment -or
    ($endpoint.Scheme -ne 'https' -and !($endpoint.Scheme -eq 'http' -and $endpoint.IsLoopback))) {
    throw 'Use an HTTPS API origin or a loopback HTTP origin, without credentials, path or query.'
}
if (!(Test-Path -LiteralPath $compiler)) { throw 'The x64 .NET Framework 4.x C# compiler is required.' }
New-Item -ItemType Directory -Force -Path $work,$release | Out-Null
if (!(Test-Path -LiteralPath $sdkPackage)) {
    Invoke-WebRequest -UseBasicParsing -Uri "https://api.nuget.org/v3-flatcontainer/microsoft.web.webview2/$sdkVersion/microsoft.web.webview2.$sdkVersion.nupkg" -OutFile "$sdkPackage.part"
    Move-Item -LiteralPath "$sdkPackage.part" -Destination $sdkPackage
}
if ((Get-FileHash -LiteralPath $sdkPackage -Algorithm SHA256).Hash -ne $sdkHash) { throw 'WebView2 SDK checksum mismatch.' }
Expand-Archive -LiteralPath $sdkPackage -DestinationPath $sdk -Force
$loader = Join-Path $sdk 'runtimes/win-x64/native/WebView2Loader.dll'
$managed = Join-Path $sdk 'lib/net462'
$core = Join-Path $managed 'Microsoft.Web.WebView2.Core.dll'
$forms = Join-Path $managed 'Microsoft.Web.WebView2.WinForms.dll'

Push-Location $root
$oldApi = $env:VITE_API_BASE_URL
try {
    $env:VITE_API_BASE_URL = $endpoint.GetLeftPart([UriPartial]::Authority)
    $env:VITE_API_BASE_URL | Set-Content -LiteralPath "$work/api-origin.txt" -Encoding ASCII
    & npm.cmd run build -- --outDir build/windows/web
    if ($LASTEXITCODE) { throw 'Production frontend build failed.' }

    # Bundle only the static output, using URL separators even on Windows.
    Add-Type -AssemblyName System.IO.Compression,System.IO.Compression.FileSystem
    $zip = [IO.Compression.ZipArchive]::new([IO.File]::Create($bundle), [IO.Compression.ZipArchiveMode]::Create)
    try {
        foreach ($file in Get-ChildItem -LiteralPath $web -Recurse -File -Force) {
            $name = $file.FullName.Substring($web.Length + 1).Replace('\','/')
            if ($name -notmatch '^(index\.html|manifest\.webmanifest|favicon\.svg|icons\.svg|ministry-health-logo\.png|assets/[\w.\-]+\.(js|css|woff2|png|svg)|research/[\w.\-]+\.(png|pdf))$') {
                if ($name -eq 'research/README.md') { continue }
                throw "Review unexpected frontend file before shipping: $name"
            }
            [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $file.FullName, $name) | Out-Null
        }
    } finally { $zip.Dispose() }

    # Use the original 224px Ministry PNG as the Windows icon image.
    $png = [IO.File]::ReadAllBytes((Join-Path $web 'ministry-health-logo.png'))
    $writer = New-Object IO.BinaryWriter([IO.File]::Create($icon))
    try {
        $writer.Write([byte[]](0,0,1,0,1,0,224,224,0,0,1,0,32,0))
        $writer.Write([int]$png.Length)
        $writer.Write([int]22)
        $writer.Write($png)
    } finally { $writer.Dispose() }

    & $compiler /nologo /target:winexe /platform:x64 /optimize+ "/out:$exe" "/win32icon:$icon" "/win32manifest:$root\desktop\windows\app.manifest" `
        /reference:System.IO.Compression.dll "/reference:$core" "/reference:$forms" `
        "/resource:$bundle,web.zip" "/resource:$loader,WebView2Loader.dll" `
        "/resource:$work/api-origin.txt,api-origin.txt" `
        "/resource:$core,Microsoft.Web.WebView2.Core.dll" "/resource:$forms,Microsoft.Web.WebView2.WinForms.dll" `
        "/resource:$sdk/LICENSE.txt,WebView2-LICENSE.txt" "/resource:$sdk/NOTICE.txt,WebView2-NOTICE.txt" `
        @source
    if ($LASTEXITCODE) { throw 'Windows desktop compilation failed.' }

    $test = Start-Process -FilePath $exe -ArgumentList '--smoke-test' -PassThru -WindowStyle Hidden
    if (!$test.WaitForExit(60000)) { $test.Kill(); throw 'Desktop startup test timed out.' }
    if ($test.ExitCode -ne 0) { throw "Desktop startup test failed. See $env:TEMP\GovCare-EHR-smoke.log" }

    Copy-Item -LiteralPath $exe -Destination $release -Force
    Copy-Item -LiteralPath "$sdk/LICENSE.txt" -Destination "$release/WebView2-LICENSE.txt" -Force
    Copy-Item -LiteralPath "$sdk/NOTICE.txt" -Destination "$release/WebView2-NOTICE.txt" -Force
    if ($Standalone) { return }
    $hash = (Get-FileHash -LiteralPath $exe -Algorithm SHA256).Hash
    "$hash  GovCare-EHR.exe" | Set-Content -Encoding ASCII -LiteralPath "$release/SHA256.txt"
    "API origin: $env:VITE_API_BASE_URL" | Set-Content -Encoding ASCII -LiteralPath "$release/Server.txt"
    Copy-Item -LiteralPath 'desktop/windows/README.md' -Destination $release -Force
    $files = 'GovCare-EHR.exe','WebView2-LICENSE.txt','WebView2-NOTICE.txt','SHA256.txt','Server.txt','README.md'
    $files = $files | ForEach-Object { Join-Path $release $_ }
    Compress-Archive -LiteralPath $files -DestinationPath "$release/GovCare-EHR-V61-win-x64.zip" -Force
    Write-Host "Desktop startup verified. Windows release in $release"
} finally {
    $env:VITE_API_BASE_URL = $oldApi
    Pop-Location
}
