// Standalone test host. Only connects to the loopback synthetic fixture in verify-ckd-display.mjs.
using System;
using System.IO;
using System.Threading.Tasks;
using System.Windows.Forms;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

static class CkdDisplayWebViewTest {
    [STAThread]
    static int Main(string[] args) {
        int result=1;
        using (var window=new Form { Width=1366, Height=900, Opacity=0, ShowInTaskbar=false })
        using (var view=new WebView2 { Dock=DockStyle.Fill }) {
            window.Controls.Add(view);
            window.Shown+=async delegate {
                try {
                    var env=await CoreWebView2Environment.CreateAsync(null, Path.Combine(AppDomain.CurrentDomain.BaseDirectory,"ckd-qa-profile"));
                    var options=env.CreateCoreWebView2ControllerOptions();
                    options.IsInPrivateModeEnabled=true;
                    await view.EnsureCoreWebView2Async(env,options);
                    var browser=view.CoreWebView2;
                    var downloaded=new TaskCompletionSource<bool>();
                    browser.NavigationStarting+=delegate(object sender,CoreWebView2NavigationStartingEventArgs e){
                        if(!e.Uri.StartsWith("http://127.0.0.1:18561/",StringComparison.Ordinal)) e.Cancel=true;
                    };
                    browser.DownloadStarting+=delegate(object sender, CoreWebView2DownloadStartingEventArgs e){
                        e.Handled=true;
                        e.ResultFilePath=Path.GetFullPath(args[1]);
                        var op=e.DownloadOperation;
                        op.StateChanged+=delegate{
                            if(op.State!=CoreWebView2DownloadState.InProgress)
                                downloaded.TrySetResult(op.State==CoreWebView2DownloadState.Completed);
                        };
                    };
                    browser.Navigate("http://127.0.0.1:18561/ckd-qa");
                    for(int step=0;step<80;step++){
                        await Task.Delay(300);
                        var ready=await browser.ExecuteScriptAsync("['99.99%', '99.97%', 'Severe low potassium'].every(s=>document.body.innerText.includes(s))");
                        if(ready!="true")continue;
                        await browser.ExecuteScriptAsync("document.documentElement.classList.add('dark')");
                        await Task.Delay(900);
                        using(var file=File.Create(args[0]))await browser.CapturePreviewAsync(CoreWebView2CapturePreviewImageFormat.Png,file);
                        await browser.ExecuteScriptAsync("document.querySelector('[aria-describedby=ckd-zip-info]').click()");
                        if(await Task.WhenAny(downloaded.Task,Task.Delay(12000))!=downloaded.Task || !await downloaded.Task)
                            throw new IOException("WebView2 ZIP download failed.");
                        await browser.ExecuteScriptAsync("Array.from(document.querySelectorAll('.ckd-navigation button')).find(b=>b.textContent==='Trends').click()");
                        for(int check=0;check<25;check++){
                            await Task.Delay(250);
                            if(await browser.ExecuteScriptAsync("!!document.querySelector('.renal-trends .recharts-line-dot')")== "true"){
                                Console.WriteLine("WebView2 "+env.BrowserVersionString+" verified both scores, priority finding and trend.");
                                result=0;
                                break;
                            }
                        }
                        break;
                    }
                }catch(Exception ex){ Console.WriteLine(ex); }
                finally {window.Close();}
            };
            Application.Run(window);
        }
        return result;
    }
}
