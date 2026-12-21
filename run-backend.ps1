$env:SPRING_PROFILES_ACTIVE = "local"

$localProps = Join-Path $PSScriptRoot "src\\main\\resources\\application-local.properties"
$localPropsExample = Join-Path $PSScriptRoot "src\\main\\resources\\application-local.properties.example"

if (-not (Test-Path $localProps) -and -not $env:DB_URL) {
    Write-Warning "No application-local.properties found and DB_URL is not set. Backend will start with the embedded H2 database from application.properties."
    if (Test-Path $localPropsExample) {
        Write-Warning "Optional: copy $localPropsExample to $localProps if you want to point the app at PostgreSQL instead."
    }
}

$maven = Join-Path $PSScriptRoot "apache-maven-3.9.14\bin\mvn.cmd"

if (-not (Test-Path $maven)) {
    Write-Error "Bundled Maven not found at $maven"
    exit 1
}

& $maven spring-boot:run
