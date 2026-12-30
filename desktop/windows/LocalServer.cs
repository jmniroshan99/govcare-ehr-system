using System;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;

internal class LocalServer : Form
{
    private static readonly string App = AppDomain.CurrentDomain.BaseDirectory;
    private readonly string data;
    private readonly bool test;
    private Process java, ml;
    private bool running, databaseStarted;
    private string owner, password;
    private readonly Label status = new Label { Dock = DockStyle.Fill, TextAlign = ContentAlignment.MiddleCenter };
    private const string Address = "http://127.0.0.1:17402";
    private const string MlAddress = "http://127.0.0.1:17801";
    private const string Admin = "superadmin@govcare.gov.lk";

    internal LocalServer(bool verify)
    {
        test = verify;
        data = test ? Path.Combine(App, "verification-data") :
            Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "GovCare EHR", "Standalone");
        Text = "GovCare EHR";
        Icon = Icon.ExtractAssociatedIcon(Application.ExecutablePath);
        ClientSize = new Size(500, 232);
        FormBorderStyle = FormBorderStyle.FixedDialog;
        StartPosition = FormStartPosition.CenterScreen;
        MaximizeBox = false;
        Font = new Font("Segoe UI", 10);
        BackColor = Color.FromArgb(244,250,248);
        ForeColor = Color.FromArgb(18,49,45);
        Controls.Add(status);
        Controls.Add(new Label { Text = "GovCare EHR", Dock = DockStyle.Top, Height = 85,
            ForeColor = Color.FromArgb(0,117,97), Font = new Font("Segoe UI", 22, FontStyle.Bold),
            TextAlign = ContentAlignment.BottomCenter });
        Controls.Add(new ProgressBar { Dock = DockStyle.Bottom, Style = ProgressBarStyle.Marquee, Height = 6 });
        if (test) { ShowInTaskbar = false; Opacity = 0; }
        FormClosing += delegate(object sender, FormClosingEventArgs e) { if (running) e.Cancel = true; };
        Shown += OpenWorkspace;
    }

    private async void OpenWorkspace(object sender, EventArgs args)
    {
        running = true;
        try
        {
            Directory.CreateDirectory(data);
            status.Text = "Preparing the local PostgreSQL database...";
            await Task.Run((Action)StartDatabase);
            status.Text = "Starting the GovCare API and renal service...\nThe first launch may take several minutes.";
            await Task.Run((Action)StartServices);
            if (await Task.Run(() => Sql("select configured from desktop_setup;")) == "f")
            {
                string firstPassword = test ? Secret() : AskPassword();
                if (firstPassword == null) return;
                var encoded = Convert.ToBase64String(Encoding.UTF8.GetBytes(firstPassword));
                string changed = Sql("begin; update app_users set status='active', must_change_password=false," +
                    "password_hash=crypt(convert_from(decode('" + encoded + "','base64'),'UTF8'),gen_salt('bf',12)) " +
                    "where auth_uid='spring-superadmin' and role='super_admin' and email='" + Admin + "' " +
                    "and exists (select 1 from desktop_setup where not configured) returning email;" +
                    "update desktop_setup set configured=true where exists (select 1 from app_users " +
                    "where auth_uid='spring-superadmin' and status='active'); commit;");
                if (changed != Admin) throw new Exception("Administrator setup could not be confirmed.");
                if (test) VerifyAdmin(firstPassword);
            }
            if (test && Sql(@"select count(*) from admissions a join patient_bed_assignments x on x.admission_id=a.id
                    join beds b on b.id=x.bed_id where a.admission_no='QA-BED-01' and x.active and a.bed_id=b.id
                    and b.current_admission_id=a.id and b.current_patient_id=a.patient_id and b.status='OCCUPIED'") != "1")
                throw new Exception("The verification bed assignment was not persisted.");
            status.Text = "Opening your workspace...";
            using (var client = new GovCareWindow())
            {
                Hide();
                client.ShowDialog();
                if (Environment.ExitCode != 0) throw new Exception("The desktop client failed to open. Check the WebView2 runtime.");
            }
        }
        catch (Exception error)
        {
            Environment.ExitCode = 1;
            if (test) File.WriteAllText(Path.Combine(App,"verify-error.log"),error.ToString());
            else MessageBox.Show(error.Message + "\n\nLocal files and logs:\n" + data, Text, MessageBoxButtons.OK, MessageBoxIcon.Error);
        }
        finally
        {
            status.Text = "Stopping local services...";
            if (!test) Show();
            Shutdown();
            running = false;
            Close();
        }
    }

    private static string Secret()
    {
        var bytes = new byte[36];
        using (var rng = RandomNumberGenerator.Create()) rng.GetBytes(bytes);
        return Convert.ToBase64String(bytes);
    }

    private void StartDatabase()
    {
        foreach (var port in new[] {17402,17801,17432})
        {
            var probe = new TcpListener(IPAddress.Loopback, port);
            try { probe.ExclusiveAddressUse = true; probe.Start(); }
            catch (SocketException) { throw new Exception("Local port " + port + " is in use. Close the conflicting service or restart Windows."); }
            finally { probe.Stop(); }
        }
        string key = Path.Combine(data,"database.key");
        string cluster = Path.Combine(data,"postgres");
        if (!File.Exists(key))
        {
            if (Directory.Exists(cluster)) throw new Exception("The database key is missing. Restore the original key before starting.");
            var secrets = Encoding.UTF8.GetBytes(Secret() + "\n" + Secret());
            File.WriteAllBytes(key, ProtectedData.Protect(secrets, null, DataProtectionScope.CurrentUser));
        }
        var values = Encoding.UTF8.GetString(ProtectedData.Unprotect(File.ReadAllBytes(key),null,DataProtectionScope.CurrentUser)).Split('\n');
        owner = values[0]; password = values[1];
        if (!Directory.Exists(cluster))
        {
            string temp = "new-" + Guid.NewGuid().ToString("N");
            var pw = Path.Combine(data, "init-password.tmp");
            try
            {
                File.WriteAllText(pw,owner,Encoding.ASCII);
                Command("initdb", "-D " + temp + " -U govcare_owner --locale=C -E UTF8 -A scram-sha-256 --pwfile=init-password.tmp");
                Directory.Move(Path.Combine(data,temp),cluster);
            }
            finally { File.Delete(pw); }
        }
        Command("pg_ctl", "start -D postgres -w -t 60 -l postgres.log -o \"-p 17432 -h 127.0.0.1\"");
        databaseStarted = true;
        Sql("select 'create role govcare login password ''" + password + "''' where not exists (select from pg_roles where rolname='govcare') \\gexec\n" +
            "select 'create database govcare_ehr owner govcare' where not exists (select from pg_database where datname='govcare_ehr') \\gexec\n", true);
    }

    private void StartServices()
    {
        string serviceKey = Secret();
        ml = Start(@"python\python.exe", "-B -m waitress --listen=127.0.0.1:17801 ml_server.wsgi:application",
            "GOVCARE_RENAL_JWT_SECRET",serviceKey,"DJANGO_SECRET_KEY",Secret(),"OPENBLAS_NUM_THREADS","1","OMP_NUM_THREADS","1",
            "MPLCONFIGDIR",Path.Combine(data,"matplotlib"));
        java = Start(@"java\bin\java.exe", "-Xmx1024m -jar server.jar",
            "DEBUG","false","TRACE","false","SPRING_DATASOURCE_URL","jdbc:postgresql://127.0.0.1:17432/govcare_ehr",
            "SERVER_ADDRESS","127.0.0.1","SERVER_PORT","17402","DB_URL","jdbc:postgresql://127.0.0.1:17432/govcare_ehr",
            "DB_USERNAME","govcare","DB_PASSWORD",password,"JWT_SECRET",Secret(),"GOVCARE_RENAL_JWT_SECRET",serviceKey,
            "GOVCARE_RENAL_ML_URL",MlAddress,"GOVCARE_FLYWAY_REPAIR_ON_STARTUP","false",
            "SPRING_FLYWAY_LOCATIONS","classpath:db/migration,filesystem:setup",
            "STORAGE_ROOT",Path.Combine(data,"documents"),"LOG_FILE",Path.Combine(data,"logs","api.log"),
            "MANAGEMENT_ENDPOINT_HEALTH_SHOW_DETAILS","never","CORS_ORIGIN","http://127.0.0.1:5300");
        for (int i = 0; i < 240; i++)
        {
            if (java.HasExited || ml.HasExited) throw new Exception((java.HasExited ? "Spring API" : "Renal service") + " stopped during startup. See the local logs.");
            if (Healthy(Address+"/actuator/health","\"UP\"") && Healthy(MlAddress+"/health/","\"ready\"")) return;
            Thread.Sleep(750);
        }
        throw new Exception("The local services did not become ready within the startup timeout.");
    }

    private static bool Healthy(string url, string expected)
    {
        try
        {
            var request = WebRequest.CreateHttp(url);
            request.Proxy = null;
            request.Timeout = 4000;
            request.ReadWriteTimeout = 4000;
            using (var response = request.GetResponse())
            using (var reader = new StreamReader(response.GetResponseStream())) return reader.ReadToEnd().Contains(expected);
        }
        catch (WebException) { return false; }
    }

    private Process Start(string file, string args, params string[] env)
    {
        var info = new ProcessStartInfo(Path.Combine(App,file),args) {
            WorkingDirectory = App, UseShellExecute=false, CreateNoWindow=true, RedirectStandardError=true, RedirectStandardOutput=true };
        // Keep developer and hospital server overrides out of the local installation.
        foreach (string key in new System.Collections.ArrayList(info.EnvironmentVariables.Keys))
        {
            if (key.StartsWith("SPRING_",StringComparison.OrdinalIgnoreCase) ||
                key.StartsWith("GOVCARE_",StringComparison.OrdinalIgnoreCase) ||
                key.StartsWith("LOGGING_",StringComparison.OrdinalIgnoreCase) ||
                key.StartsWith("DB_",StringComparison.OrdinalIgnoreCase) ||
                key.StartsWith("JWT_",StringComparison.OrdinalIgnoreCase)) info.EnvironmentVariables.Remove(key);
        }
        foreach (string key in new[]{"JAVA_TOOL_OPTIONS","_JAVA_OPTIONS","JDK_JAVA_OPTIONS","DJANGO_SETTINGS_MODULE"})
            info.EnvironmentVariables.Remove(key);
        for (int i=0;i<env.Length;i+=2) info.EnvironmentVariables[env[i]]=env[i+1];
        var process = new Process { StartInfo=info };
        process.ErrorDataReceived += delegate(object sender,DataReceivedEventArgs e) {
            if (e.Data != null) try { File.AppendAllText(Path.Combine(data,Path.GetFileName(file)+".log"), e.Data+Environment.NewLine); } catch (IOException) {}
        };
        process.Start();
        process.BeginErrorReadLine();
        process.BeginOutputReadLine();
        return process;
    }

    private string Sql(string sql, bool bootstrap=false)
    {
        return Command("psql","-w -X -qAt -v ON_ERROR_STOP=1 -h 127.0.0.1 -p 17432 " +
            (bootstrap ? "-U govcare_owner -d postgres" : "-U govcare -d govcare_ehr"), sql, bootstrap ? owner : password);
    }

    private string Command(string name,string args,string input=null,string secret=null)
    {
        // The long-running postgres process inherits pg_ctl's pipes on Windows.
        // Never wait for EOF on its handles while the database is running.
        bool capture = name!="pg_ctl";
        var info = new ProcessStartInfo(Path.Combine(App,@"postgres\bin",name+".exe"),args) {
            WorkingDirectory=data, UseShellExecute=false, CreateNoWindow=true, RedirectStandardInput=capture,
            RedirectStandardOutput=capture, RedirectStandardError=capture };
        if (secret!=null) info.EnvironmentVariables["PGPASSWORD"]=secret;
        using (var process=Process.Start(info))
        {
            var output=capture ? process.StandardOutput.ReadToEndAsync() : Task.FromResult("");
            var errors=capture ? process.StandardError.ReadToEndAsync() : Task.FromResult("See postgres.log for details.");
            if (input!=null) process.StandardInput.WriteLine(input);
            if (capture) process.StandardInput.Close();
            if (!process.WaitForExit(240000)) { process.Kill(); throw new TimeoutException(name+" timed out."); }
            if (process.ExitCode!=0) throw new Exception(name+" failed. "+(input==null ? errors.Result : errors.Result.Split('\n')[0]));
            return output.Result.Trim();
        }
    }

    private void Shutdown()
    {
        foreach (var process in new[]{java,ml})
        {
            if (process==null) continue;
            try { if (!process.HasExited) { process.Kill(); process.WaitForExit(10000); } }
            catch (InvalidOperationException) {}
            process.Dispose();
        }
        if (databaseStarted)
        {
            try { Command("pg_ctl","stop -D postgres -m fast -w -t 60"); }
            catch (Exception error) { Environment.ExitCode=1; File.AppendAllText(Path.Combine(data,"shutdown.log"),error.Message); }
        }
    }

    private string AskPassword()
    {
        using (var dialog = new Form { Text="Set up your administrator account", ClientSize=new Size(480,285), Font=Font,
            StartPosition=FormStartPosition.CenterParent, FormBorderStyle=FormBorderStyle.FixedDialog, MaximizeBox=false, MinimizeBox=false })
        {
            var first=new TextBox { Left=25,Top=98,Width=425,UseSystemPasswordChar=true };
            var again=new TextBox { Left=25,Top=166,Width=425,UseSystemPasswordChar=true };
            var save=new Button { Text="Create account", Left=295,Top=222,Width=155,Height=36,DialogResult=DialogResult.OK };
            dialog.Controls.AddRange(new Control[]{new Label { Text="Sign in as "+Admin,Left=25,Top=22,AutoSize=true },
                new Label { Text="New password (at least 12 characters)",Left=25,Top=70,AutoSize=true },first,
                new Label { Text="Confirm password",Left=25,Top=138,AutoSize=true },again,save});
            dialog.AcceptButton=save;
            while (dialog.ShowDialog(this)==DialogResult.OK)
            {
                if (first.Text==again.Text && first.Text.Trim().Length>=12 && Encoding.UTF8.GetByteCount(first.Text)<=72) return first.Text;
                MessageBox.Show("Enter matching passwords of at least 12 characters, up to 72 UTF-8 bytes.");
            }
            return null;
        }
    }

    private void VerifyAdmin(string temporary)
    {
        using (var client = new WebClient { Proxy = null })
        {
            client.Headers[HttpRequestHeader.ContentType]="application/json";
            var response=client.UploadString(Address+"/api/auth/local-login","{\"email\":\""+Admin+"\",\"password\":\""+temporary+"\"}");
            if (!response.Contains("\"super_admin\"") || !response.Contains("\"token\"")) throw new Exception("Administrator test failed.");
            // Only --verify-install uses this disposable database in the test installation.
            if (!test || data != Path.Combine(App,"verification-data")) throw new InvalidOperationException();
            var json = new System.Web.Script.Serialization.JavaScriptSerializer();
            string token = (string)json.Deserialize<System.Collections.Generic.Dictionary<string, object>>(response)["token"];
            string admission = Sql(@"with p as (
                  insert into patients(hospital_id,patient_no,full_name,date_of_birth,gender)
                  select hospital_id,'QA-BED-01','Synthetic Windows Test','1990-01-01','male'
                  from app_users where auth_uid='spring-superadmin' returning id,hospital_id)
                insert into admissions(hospital_id,patient_id,admission_no)
                select hospital_id,id,'QA-BED-01' from p returning id;");
            string bed = Sql(@"select b.id from beds b join wards w on w.id=b.ward_id
                where w.ward_type='GENERAL_MEDICAL_WARD' and w.gender_restriction='MALE'
                and b.status='AVAILABLE' order by b.bed_code limit 1;");
            var url = Address+"/api/admissions/"+Guid.Parse(admission)+"/";
            Func<string,object,string> post = (action, body) => {
                client.Headers[HttpRequestHeader.Authorization] = "Bearer "+token;
                client.Headers[HttpRequestHeader.ContentType] = "application/json";
                return client.UploadString(url+action,json.Serialize(body));
            };
            Guid.Parse(bed);
            var reserved = post("reserve-bed",new { bedId=bed, reservationMinutes=30 });
            var reservation = json.Deserialize<System.Collections.Generic.Dictionary<string, object>>(reserved)["id"];
            if (!post("bed-suggestions",new {}).Contains(reservation.ToString()))
                throw new Exception("Reserved bed missing from suggestions.");
            post("allocate-bed",new { bedId=bed, reservationId=reservation });

        }
    }
}
