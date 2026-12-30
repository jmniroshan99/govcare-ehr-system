param([Parameter(Mandatory=$true)][string]$InputPdf,[Parameter(Mandatory=$true)][string]$Destination)
$ErrorActionPreference = 'Stop'
$mavenCache = Join-Path $env:USERPROFILE '.m2/repository'
$jarPaths = @(
  (Join-Path $mavenCache 'org/apache/pdfbox/pdfbox/3.0.3/pdfbox-3.0.3.jar'),
  (Join-Path $mavenCache 'org/apache/pdfbox/pdfbox-io/3.0.3/pdfbox-io-3.0.3.jar'),
  (Join-Path $mavenCache 'org/apache/pdfbox/fontbox/3.0.3/fontbox-3.0.3.jar'),
  (Join-Path $mavenCache 'commons-logging/commons-logging/1.3.3/commons-logging-1.3.3.jar')
)
foreach ($jar in $jarPaths) { if (-not (Test-Path -LiteralPath $jar)) { throw "Required PDFBox dependency is missing: $jar" } }
$javaPath = Join-Path $env:JAVA_HOME 'bin/java.exe'
if (-not (Test-Path -LiteralPath $javaPath)) { $javaPath = 'java.exe' }
& $javaPath '-Djava.awt.headless=true' -cp ($jarPaths -join ';') (Join-Path $PSScriptRoot 'InspectPdf.java') $InputPdf $Destination
if ($LASTEXITCODE -ne 0) { throw "PDF rendering failed with code $LASTEXITCODE" }
