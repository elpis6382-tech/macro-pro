using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Net;
using System.Threading;
using System.Web.Script.Serialization;
using System.Windows.Forms;

namespace KeyMacroPro
{
    // GitHub 저장소의 update/pc/latest.json 을 보고 새 버전 받기
    static class Updater
    {
        public const string Repo = "elpis6382-tech/macro-pro";
        public const string Raw = "https://raw.githubusercontent.com/" + Repo + "/main/";
        public const string Page = "https://github.com/" + Repo;
        static volatile bool busy;

        public static string Current
        {
            get { var v = typeof(Updater).Assembly.GetName().Version; return v.Major + "." + v.Minor + "." + v.Build; }
        }

        public static int Compare(string a, string b)
        {
            var p = Clean(a).Split('.'); var q = Clean(b).Split('.');
            for (int i = 0; i < Math.Max(p.Length, q.Length); i++)
            {
                int x = i < p.Length ? Num(p[i]) : 0, y = i < q.Length ? Num(q[i]) : 0;
                if (x != y) return x.CompareTo(y);
            }
            return 0;
        }
        static string Clean(string s) { s = (s ?? "0").Trim().TrimStart('v', 'V'); int k = 0; while (k < s.Length && (char.IsDigit(s[k]) || s[k] == '.')) k++; return s.Substring(0, k); }
        static int Num(string s) { int v; return int.TryParse(s, out v) ? v : 0; }

        static WebClient Client()
        {
            try { ServicePointManager.SecurityProtocol |= (SecurityProtocolType)3072; } catch { }
            var w = new WebClient();
            w.Headers[HttpRequestHeader.UserAgent] = "KeyMacroPRO";
            w.Encoding = System.Text.Encoding.UTF8;
            return w;
        }

        public static void Check(MainForm f, bool manual)
        {
            if (busy) return;
            busy = true;
            if (manual) f.ShowNote("업데이트 확인 중…");
            new Thread(() =>
            {
                string ver = null, notes = "", exe = null, err = null; long size = 0;
                try
                {
                    using (var w = Client())
                    {
                        string js = w.DownloadString(Raw + "update/pc/latest.json?t=" + DateTime.Now.Ticks);
                        var d = new JavaScriptSerializer().Deserialize<Dictionary<string, object>>(js);
                        ver = d.ContainsKey("version") ? Convert.ToString(d["version"]) : null;
                        notes = d.ContainsKey("notes") ? Convert.ToString(d["notes"]) : "";
                        exe = d.ContainsKey("exe") ? Convert.ToString(d["exe"]) : null;
                        if (d.ContainsKey("size")) size = Convert.ToInt64(d["size"]);
                        if (exe != null && !exe.StartsWith("http")) exe = Raw + exe;
                    }
                }
                catch (Exception ex) { err = ex is WebException ? "인터넷 연결을 확인해 주세요" : "업데이트 정보를 못 읽었어요"; }
                f.Later(() =>
                {
                    busy = false;
                    f.UpdateChecked();
                    if (err != null || ver == null || exe == null) { if (manual) f.ShowNote(err ?? "아직 올라온 업데이트가 없어요"); return; }
                    if (Compare(ver, Current) <= 0) { if (manual) f.ShowNote("최신 버전이에요 (" + Current + ")"); return; }
                    string msg = "지금 버전: " + Current + "\n새 버전: " + ver + (size > 0 ? "  (" + (size / 1024) + "KB)" : "") +
                                 (notes.Length > 0 ? "\n\n" + notes : "") + "\n\n매크로와 과녁, 설정은 그대로 남아요.";
                    if (Ask.Yes("새 버전이 있어요", msg, "지금 업데이트")) Download(f, exe, ver);
                });
            }) { IsBackground = true }.Start();
        }

        static void Download(MainForm f, string url, string ver)
        {
            string me = Application.ExecutablePath;
            string dir = Path.GetDirectoryName(me);
            string tmp = Path.Combine(dir, "KeyMacroPRO.update.exe");
            try { File.WriteAllText(Path.Combine(dir, ".write_test"), ""); File.Delete(Path.Combine(dir, ".write_test")); }
            catch
            {
                MessageBox.Show("프로그램이 있는 폴더에 쓸 수 없어서 업데이트를 못 해요.\n바탕화면 같은 다른 폴더로 옮기거나 관리자 권한으로 켜 주세요.", "키 매크로 PRO");
                return;
            }
            var dlg = new Form
            {
                Text = "업데이트 받는 중", FormBorderStyle = FormBorderStyle.FixedDialog, MaximizeBox = false, MinimizeBox = false, ShowInTaskbar = false,
                StartPosition = FormStartPosition.CenterScreen, TopMost = true, BackColor = Th.Panel, ForeColor = Th.Text, Font = Th.F, ClientSize = new Size(Th.P(360), Th.P(120))
            };
            var lab = Th.L("받는 중… 0%", Th.FB, Th.Text); lab.Location = new Point(Th.P(14), Th.P(14));
            var pb = new ProgressBar { Location = new Point(Th.P(14), Th.P(44)), Size = new Size(Th.P(332), Th.P(18)), Maximum = 100 };
            var no = new Btn("취소", Th.Panel2, 90) { Location = new Point(Th.P(256), Th.P(76)) };
            dlg.Controls.AddRange(new Control[] { lab, pb, no });
            var w = Client();
            bool cancelled = false;
            no.Click += (a, b) => { cancelled = true; try { w.CancelAsync(); } catch { } dlg.Close(); };
            dlg.FormClosing += (a, b) => { if (!cancelled && w.IsBusy) { cancelled = true; try { w.CancelAsync(); } catch { } } };
            w.DownloadProgressChanged += (a, e) => f.Later(() => { if (dlg.IsDisposed) return; pb.Value = Math.Max(0, Math.Min(100, e.ProgressPercentage)); lab.Text = "받는 중… " + e.ProgressPercentage + "%"; });
            w.DownloadFileCompleted += (a, e) => f.Later(() =>
            {
                try { if (!dlg.IsDisposed) dlg.Close(); } catch { }
                w.Dispose();
                if (e.Cancelled || cancelled) { try { File.Delete(tmp); } catch { } f.ShowNote("업데이트를 취소했어요"); return; }
                if (e.Error != null || !File.Exists(tmp) || new FileInfo(tmp).Length < 20000) { try { File.Delete(tmp); } catch { } f.ShowNote("받기 실패: 인터넷 연결을 확인해 주세요"); return; }
                try
                {
                    f.SaveNow();
                    Process.Start(new ProcessStartInfo(tmp, "--replace \"" + me + "\" " + Process.GetCurrentProcess().Id) { UseShellExecute = false, WorkingDirectory = dir });
                    f.QuitForUpdate();
                }
                catch { f.ShowNote("새 버전을 실행하지 못했어요"); }
            });
            w.DownloadFileAsync(new Uri(url + "?t=" + DateTime.Now.Ticks), tmp);
            dlg.Show();
        }

        // 새 exe가 「--replace 원래경로 pid」로 켜졌을 때: 원래 프로그램이 꺼지길 기다렸다가 덮어쓰고 다시 켜기
        public static bool HandleArgs(string[] args)
        {
            if (args.Length >= 3 && args[0] == "--replace")
            {
                string target = args[1];
                int pid; int.TryParse(args[2], out pid);
                try { var p = Process.GetProcessById(pid); p.WaitForExit(15000); } catch { }
                string me = Application.ExecutablePath;
                bool ok = false;
                for (int i = 0; i < 40 && !ok; i++)
                {
                    try { File.Copy(me, target, true); ok = true; }
                    catch { Thread.Sleep(250); }
                }
                try { Process.Start(new ProcessStartInfo(target, ok ? "--updated" : "") { UseShellExecute = false, WorkingDirectory = Path.GetDirectoryName(target) }); } catch { }
                if (!ok) MessageBox.Show("업데이트 파일을 바꾸지 못했어요. 프로그램을 끄고 다시 해 주세요.", "키 매크로 PRO");
                return true;
            }
            // 지난번 업데이트 파일 지우기
            ThreadPool.QueueUserWorkItem(_ =>
            {
                try
                {
                    string up = Path.Combine(Path.GetDirectoryName(Application.ExecutablePath), "KeyMacroPRO.update.exe");
                    if (!string.Equals(up, Application.ExecutablePath, StringComparison.OrdinalIgnoreCase))
                        for (int i = 0; i < 20 && File.Exists(up); i++) { try { File.Delete(up); } catch { Thread.Sleep(500); } }
                }
                catch { }
            });
            return false;
        }
    }
}
