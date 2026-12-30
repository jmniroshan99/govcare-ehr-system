using System;
using System.Drawing;
using System.IO;
using System.IO.Compression;
using System.Reflection;
using System.Threading.Tasks;
using System.Windows.Forms;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

[assembly: AssemblyTitle("GovCare EHR")]
[assembly: AssemblyProduct("GovCare EHR")]
[assembly: AssemblyDescription("GovCare Electronic Health Records desktop client")]
[assembly: AssemblyVersion("61.0.0.0")]

internal static class Program
{
    internal static readonly string Data = Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "GovCare EHR");
    internal static bool SmokeTest;
    internal static bool CheckServer;
    internal static string ApiOrigin;

    [STAThread]
    private static int Main(string[] args)
    {
        CheckServer = args.Length == 1 && (args[0] == "--check-server" || args[0] == "--verify-install");
        SmokeTest = CheckServer || (args.Length == 1 && args[0] == "--smoke-test");
        AppDomain.CurrentDomain.AssemblyResolve += ResolveWebView;
        Application.EnableVisualStyles();
        Application.SetCompatibleTextRenderingDefault(false);
        try
        {
            using (var reader = new StreamReader(Resource("api-origin.txt"))) ApiOrigin = reader.ReadToEnd().Trim();
#if STANDALONE
            if (!SmokeTest || args[0] == "--verify-install")
            {
                bool created;
                using (var mutex = new System.Threading.Mutex(true, @"Local\GovCareEHRStandalone", out created))
                {
                    if (!created)
                    {
                        if (!SmokeTest) MessageBox.Show("GovCare is already running. Check the taskbar.");
                        return 1;
                    }
                    Application.Run(new LocalServer(SmokeTest));
                }
            }
            else
#endif
            Application.Run(new GovCareWindow());
            return Environment.ExitCode;
        }
        catch (Exception error) { Fail(error); return 1; }
    }

    internal static Stream Resource(string name)
    {
        Stream stream = typeof(Program).Assembly.GetManifestResourceStream(name);
        if (stream == null) throw new InvalidDataException("Missing application component: " + name);
        return stream;
    }

    private static Assembly ResolveWebView(object sender, ResolveEventArgs args)
    {
        string name = new AssemblyName(args.Name).Name;
        if (name != "Microsoft.Web.WebView2.Core" && name != "Microsoft.Web.WebView2.WinForms") return null;
        using (Stream source = Resource(name + ".dll"))
        using (var buffer = new MemoryStream())
        {
            source.CopyTo(buffer);
            return Assembly.Load(buffer.ToArray());
        }
    }

    // WebView2 requires its native x64 loader on disk. Keep it separate from the web content.
    internal static string PrepareLoader()
    {
        string folder = Path.Combine(Data, "Runtime", "1.0.4402.50");
        Directory.CreateDirectory(folder);
        string path = Path.Combine(folder, "WebView2Loader.dll");
        using (Stream source = Resource("WebView2Loader.dll"))
        {
            if (!File.Exists(path))
            {
                string staging = Path.Combine(folder, Path.GetRandomFileName());
                try
                {
                    using (var file = File.Open(staging, FileMode.CreateNew, FileAccess.Write)) source.CopyTo(file);
                    try { File.Move(staging, path); }
                    catch (IOException) { if (!File.Exists(path)) throw; }
                }
                finally { File.Delete(staging); }
                source.Position = 0;
            }
            using (var file = File.OpenRead(path))
            using (var hash = System.Security.Cryptography.SHA256.Create())
            {
                if (!System.Linq.Enumerable.SequenceEqual(hash.ComputeHash(file), hash.ComputeHash(source)))
                    throw new InvalidDataException("The WebView2 loader does not match this release. Remove " + path + " and reopen GovCare.");
            }
        }
        return folder;
    }

    internal static void Fail(Exception error)
    {
        Environment.ExitCode = 1;
        if (SmokeTest) File.WriteAllText(Path.Combine(Path.GetTempPath(), "GovCare-EHR-smoke.log"), error.ToString());
        else MessageBox.Show(error.GetBaseException().Message + "\n\nCheck the Microsoft Edge WebView2 Runtime and reopen GovCare.",
            "GovCare EHR could not start", MessageBoxButtons.OK, MessageBoxIcon.Error);
    }
}

internal sealed class GovCareWindow : Form
{
    // Intercept the existing allowed frontend origin inside this WebView only.
    // No listening socket, development server or filesystem request handler is needed.
    private const string Origin = "http://127.0.0.1:5300/";
    private readonly WebView2 view = new WebView2 { Dock = DockStyle.Fill };
    private readonly ZipArchive web = new ZipArchive(Program.Resource("web.zip"), ZipArchiveMode.Read);
    private bool servedLogin;

    internal GovCareWindow()
    {
        Text = "GovCare EHR";
        Icon = Icon.ExtractAssociatedIcon(Application.ExecutablePath);
        BackColor = Color.FromArgb(244, 250, 248);
        MinimumSize = new Size(700, 480);
        StartPosition = FormStartPosition.CenterScreen;
        Size = new Size(1200, 800);
        if (Program.SmokeTest) { ShowInTaskbar = false; Opacity = 0; }
        else WindowState = FormWindowState.Maximized;
        Controls.Add(view);
        Shown += Start;
        FormClosed += delegate { web.Dispose(); };
    }

    private async void Start(object sender, EventArgs args)
    {
        try
        {
            CoreWebView2Environment.SetLoaderDllFolderPath(Program.PrepareLoader());
            var environment = await CoreWebView2Environment.CreateAsync(null, Path.Combine(Program.Data, "WebView2"));
            var options = environment.CreateCoreWebView2ControllerOptions();
            options.IsInPrivateModeEnabled = Program.SmokeTest;
            // Never reuse local auth state between different server builds.
            using (var hash = System.Security.Cryptography.SHA256.Create())
            {
                var id = hash.ComputeHash(System.Text.Encoding.UTF8.GetBytes(Program.ApiOrigin));
                options.ProfileName = (Program.SmokeTest ? "Test-" : "GovCare-") + BitConverter.ToString(id, 0, 12);
            }
            await view.EnsureCoreWebView2Async(environment, options);
            var browser = view.CoreWebView2;
            browser.Settings.IsWebMessageEnabled = false;
            browser.Settings.AreHostObjectsAllowed = false;
            browser.Settings.IsPasswordAutosaveEnabled = false;
            browser.Settings.IsGeneralAutofillEnabled = false;
            browser.AddWebResourceRequestedFilter(Origin + "*", CoreWebView2WebResourceContext.All,
                CoreWebView2WebResourceRequestSourceKinds.All);
            browser.WebResourceRequested += Serve;
            browser.NavigationStarting += delegate(object s, CoreWebView2NavigationStartingEventArgs e) {
                if (!e.Uri.StartsWith(Origin, StringComparison.Ordinal)) e.Cancel = true;
            };
            browser.Navigate(Program.SmokeTest ? Origin + "login" : Origin);
            if (Program.SmokeTest) await VerifyStartup(browser);
        }
        catch (Exception error)
        {
            if (!IsDisposed) { Program.Fail(error); Close(); }
        }
    }

    private void Serve(object sender, CoreWebView2WebResourceRequestedEventArgs args)
    {
        var uri = new Uri(args.Request.Uri);
        if (uri.GetLeftPart(UriPartial.Authority) + "/" != Origin) return;
        var entry = web.GetEntry(uri.AbsolutePath.TrimStart('/'));
        if (entry == null && args.ResourceContext == CoreWebView2WebResourceContext.Document)
            entry = web.GetEntry("index.html");
        var environment = view.CoreWebView2.Environment;
        if (entry == null)
        {
            args.Response = environment.CreateWebResourceResponse(null, 404, "Not Found", "");
            return;
        }
        if (entry.FullName.StartsWith("assets/Login-", StringComparison.Ordinal) && entry.Name.EndsWith(".js"))
            servedLogin = true;
        var data = new MemoryStream();
        using (var stream = entry.Open()) stream.CopyTo(data);
        data.Position = 0;
        args.Response = environment.CreateWebResourceResponse(data, 200, "OK",
            "Content-Type: " + MimeType(entry.Name) + "\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff");
    }

    private static string MimeType(string name)
    {
        switch (Path.GetExtension(name))
        {
            case ".html": return "text/html; charset=utf-8";
            case ".css": return "text/css";
            case ".js": return "text/javascript";
            case ".png": return "image/png";
            case ".svg": return "image/svg+xml";
            case ".pdf": return "application/pdf";
            case ".webmanifest": return "application/manifest+json";
            case ".json": return "application/json";
            case ".woff2": return "font/woff2";
            default: return "application/octet-stream";
        }
    }

    private async Task VerifyStartup(CoreWebView2 browser)
    {
        string result = "";
        for (int i = 0; i < 100; i++)
        {
            await Task.Delay(200);
            result = await browser.ExecuteScriptAsync(
                "!!(document.querySelector('input[type=email]') && document.querySelector('input[type=password]')" +
                " && document.querySelector('.workspace-loading')?.offsetWidth === 0" +
                " && document.querySelector('#root img')?.naturalWidth > 0 && window.isSecureContext)");
            if (result == "true" && servedLogin)
            {
                if (Program.CheckServer) await VerifyServer(browser);
                Close();
                return;
            }
        }
        throw new TimeoutException("Login, logo or secure browser context missing. Result: " + result);
    }

    private async Task VerifyServer(CoreWebView2 browser)
    {
        await browser.ExecuteScriptAsync(
            "fetch('" + Program.ApiOrigin + "/actuator/health', {cache:'no-store',credentials:'omit'})" +
            ".then(r=>r.json()).then(body=>window.govCareHealth=body.status==='UP')" +
            ".catch(()=>window.govCareHealth=false); void 0");
        for (int i = 0; i < 50; i++)
        {
            await Task.Delay(200);
            string healthy = await browser.ExecuteScriptAsync("window.govCareHealth");
            if (healthy == "true") return;
            if (healthy == "false") break;
        }
        throw new IOException("The GovCare API health check did not return UP from " + Program.ApiOrigin);
    }
}
