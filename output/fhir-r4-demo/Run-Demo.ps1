$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
try {
    mvn -o -q org.apache.maven.plugins:maven-dependency-plugin:3.8.1:build-classpath '-Dmdep.outputFile=demo-classpath.generated.txt'
    if ($LASTEXITCODE -ne 0) { throw "Local Maven dependencies unavailable." }
    $cp = (Get-Content -Raw demo-classpath.generated.txt).Trim()
    $report = java -cp "$cp" CheckR4.java synthetic-fhir-r4.json
    $status = $LASTEXITCODE
    $report | Set-Content -Encoding UTF8 validation.txt
    $report | Where-Object { $_ -notmatch 'dom-6|have a performer' }
    if ($status -ne 0) { throw "Verification failed. Check validation.txt." }
} finally {
    if (Test-Path -LiteralPath demo-classpath.generated.txt) { Remove-Item -LiteralPath demo-classpath.generated.txt }
    Pop-Location
}
