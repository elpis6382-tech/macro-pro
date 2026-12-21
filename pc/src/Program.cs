using System;
using System.Drawing;
using System.Reflection;
using System.Threading;
using System.Windows.Forms;

[assembly: AssemblyTitle("키 매크로 PRO")]
[assembly: AssemblyProduct("키 매크로 PRO")]
[assembly: AssemblyVersion("2.0.6.0")]
[assembly: AssemblyFileVersion("2.0.6.0")]

namespace KeyMacroPro
{
    static class Program
    {
        public static bool JustUpdated;
        [STAThread]
        static void Main(string[] args)
        {
            if (Updater.HandleArgs(args)) return;
            JustUpdated = Array.IndexOf(args, "--updated") >= 0;
            if (Native.IsWindows)
            {
                try { if (Native.SetProcessDpiAwareness(2) != 0) Native.SetProcessDPIAware(); }
                catch { try { Native.SetProcessDPIAware(); } catch { } }
                try { Native.timeBeginPeriod(1); } catch { }
            }
            bool fresh;
            using (var mx = new Mutex(true, "KeyMacroPro_SingleInstance", out fresh))
            {
                if (!fresh && JustUpdated) { try { fresh = mx.WaitOne(10000); } catch (AbandonedMutexException) { fresh = true; } }
                if (!fresh && Native.IsWindows)
                {
                    MessageBox.Show("키 매크로 PRO가 이미 켜져 있어요.\n화면 오른쪽 아래 알림 영역(트레이)을 확인하세요.", "키 매크로 PRO");
                    return;
                }
                Application.EnableVisualStyles();
                Application.SetCompatibleTextRenderingDefault(false);
                Application.ThreadException += (s, e) => Report(e.Exception);
                AppDomain.CurrentDomain.UnhandledException += (s, e) => Report(e.ExceptionObject as Exception);
                using (var g = Graphics.FromHwnd(IntPtr.Zero)) Th.Scale = Math.Max(1f, g.DpiX / 96f);
                Application.Run(new MainForm());
            }
        }

        static void Report(Exception ex)
        {
            Log.Write("오류", ex);
            try { MessageBox.Show("문제가 생겼어요:\n" + (ex != null ? ex.Message : "알 수 없음") + "\n\n자세한 기록: " + Log.FilePath, "키 매크로 PRO", MessageBoxButtons.OK, MessageBoxIcon.Warning); } catch { }
        }
    }
}
