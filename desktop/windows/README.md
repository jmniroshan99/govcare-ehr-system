# GovCare EHR V61 for Windows x64

## Full installer for a new PC

Use **GovCare-EHR-V61-Setup-x64.exe** to install the app, its API, a separate
PostgreSQL 18 database, the renal service and their Java and Python runtimes.
Read [the first-launch instructions](INSTALL.txt) before installing. The
client-only instructions below apply only to the smaller ZIP.

To build the installer, run `npm run installer:windows` in a configured Windows
checkout with Node.js 24, npm dependencies, Java 21, Maven 3.9+, PostgreSQL 18,
WebView2 and the .NET Framework compiler. Set `GOVCARE_PG_HOME` if PostgreSQL
is outside its default installation directory. Prepare a Python 3.12
environment in `ML_Server\.venv` using `ML_Server\requirements.txt`.
The build fetches the packaging tools and redistribution runtimes on first use.
It uses a dedicated Maven output directory. The final EXE and its SHA-256
checksum are written to `release/windows`. This is an unsigned evaluation build.

Run `powershell.exe -NoProfile -File scripts/verify-windows-installer.ps1` on
a prepared build PC to check the installer checksum, perform a temporary
installation, exercise first start and restart, and remove the test copy on
success. This check uses its own test database and no existing accounts.

The desktop launcher binds services only to loopback and starts a dedicated
cluster for the current Windows user. It leaves an existing PostgreSQL service
alone. The local database uses the project's migrations plus an installer-only
migration to disable seeded accounts before initial administrator enrollment.
The ML package excludes training datasets and includes the serving artifacts.

## Desktop client for an existing server

Extract the ZIP and double-click **GovCare-EHR.exe**. The desktop client includes
the production interface and the animated Ministry of Health loading screen.
No Node.js, Vite or administrator installation is needed to run the client.

Use Windows 10 or 11 x64 with .NET Framework 4.8 and the Microsoft Edge WebView2
Evergreen Runtime. If the runtime is missing, install it from
https://developer.microsoft.com/microsoft-edge/webview2/.

## Connecting to GovCare

The application uses the server listed in `Server.txt`. This file documents the
build setting. Editing it does not change the server. The default build expects
the Spring API on this PC at `http://127.0.0.1:4002`. PostgreSQL must be available
to the API. Renal ML features require the configured ML service.

In a configured development checkout, start the API with `npm run spring:api`
and the optional ML service with `npm run renal:ml`. If the full stack is
already running on the configured ports, simply open the EXE. The client
does not start, stop or install database and server services.

For a connection check, run `GovCare-EHR.exe --check-server` in a terminal.
It loads the embedded login screen in an isolated profile and checks the
server's public health endpoint. Exit code 0 means both checks passed.
On failure, review `%TEMP%\GovCare-EHR-smoke.log`.

Use your existing account and sign out before leaving a shared workstation.
The desktop profile is separate from your regular browser profile. WebView2
stores its data and the native loader under `%LOCALAPPDATA%\GovCare EHR`.
Closing the window does not sign you out.

## Building from source

On a Windows x64 build PC with Node.js 24, the .NET Framework compiler and
WebView2, run `npm ci` and then `npm run release:windows`. The first build
downloads a checksum-pinned Microsoft WebView2 SDK from NuGet. The release
appears in `release/windows` after an isolated login-screen smoke test.

To target a shared server, use
`npm run release:windows -- -ApiUrl https://ehr.example.org` with the actual
HTTPS API origin. Allow the application origin `http://127.0.0.1:5300` in
the server's CORS configuration. The client serves its embedded files inside
WebView2 without binding a local port. Distribute the ZIP with its notices.

This build is unsigned. The startup check does not validate clinical workflows
or authenticate a user. Complete deployment testing and code signing before
distributing a production build.
