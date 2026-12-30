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
                    browser.Navigate("http://127.0.0.1:18561/ckd-qa");
                    for(int step=0;step<80;step++){
                        await Task.Delay(300);
                        var ready=await browser.ExecuteScriptAsync("['99.99%', '99.97%', 'Severe low potassium'].every(s=>document.body.innerText.includes(s))");
                        if(ready!="true")continue;
                        await browser.ExecuteScriptAsync("document.documentElement.classList.add('dark')");
                        await Task.Delay(900);
                        using(var file=File.Create(args[0]))await browser.CapturePreviewAsync(CoreWebView2CapturePreviewImageFormat.Png,file);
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
