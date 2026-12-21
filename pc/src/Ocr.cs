using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.IO;
using System.Text;
using System.Threading.Tasks;

namespace KeyMacroPro
{
    // 글자 찾기: 윈도우에 들어 있는 글자 인식(Windows.Media.Ocr)을 PowerShell로 한 번 띄워 두고 계속 씀
    static class Ocr
    {
        public class Word { public int Line; public Rectangle R; public string Text; }
        static Process p;
        static readonly object lk = new object();
        public static string Lang = "";
        static int fails;

        const string Script = @"$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = New-Object System.Text.UTF8Encoding($false)
[Console]::InputEncoding = New-Object System.Text.UTF8Encoding($false)
try {
    Add-Type -AssemblyName System.Runtime.WindowsRuntime
    $asTask = ([System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object { $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1' })[0]
    function Await($op, [Type]$t) { $task = $asTask.MakeGenericMethod($t).Invoke($null, @($op)); $task.Wait(-1) | Out-Null; $task.Result }
    $null = [Windows.Storage.StorageFile, Windows.Storage, ContentType = WindowsRuntime]
    $null = [Windows.Storage.Streams.IRandomAccessStream, Windows.Storage.Streams, ContentType = WindowsRuntime]
    $null = [Windows.Graphics.Imaging.BitmapDecoder, Windows.Graphics, ContentType = WindowsRuntime]
    $null = [Windows.Graphics.Imaging.SoftwareBitmap, Windows.Graphics, ContentType = WindowsRuntime]
    $null = [Windows.Media.Ocr.OcrEngine, Windows.Foundation, ContentType = WindowsRuntime]
    $null = [Windows.Media.Ocr.OcrResult, Windows.Foundation, ContentType = WindowsRuntime]
    $null = [Windows.Globalization.Language, Windows.Globalization, ContentType = WindowsRuntime]
    $eng = $null
    try { $eng = [Windows.Media.Ocr.OcrEngine]::TryCreateFromLanguage([Windows.Globalization.Language]::new('ko')) } catch { }
    if ($eng -eq $null) { $eng = [Windows.Media.Ocr.OcrEngine]::TryCreateFromUserProfileLanguages() }
    if ($eng -eq $null) { [Console]::Out.WriteLine(""ERR`tno OCR language""); [Console]::Out.WriteLine(""END""); exit 1 }
    [Console]::Out.WriteLine(""READY`t"" + $eng.RecognizerLanguage.LanguageTag)
    [Console]::Out.Flush()
} catch {
    [Console]::Out.WriteLine(""ERR`t"" + $_.Exception.Message); [Console]::Out.WriteLine(""END""); exit 1
}
while ($true) {
    $line = [Console]::In.ReadLine()
    if ($line -eq $null -or $line -eq 'QUIT') { break }
    $path = [Text.Encoding]::Unicode.GetString([Convert]::FromBase64String($line))
    try {
        $f = Await ([Windows.Storage.StorageFile]::GetFileFromPathAsync($path)) ([Windows.Storage.StorageFile])
        $s = Await ($f.OpenAsync([Windows.Storage.FileAccessMode]::Read)) ([Windows.Storage.Streams.IRandomAccessStream])
        $d = Await ([Windows.Graphics.Imaging.BitmapDecoder]::CreateAsync($s)) ([Windows.Graphics.Imaging.BitmapDecoder])
        $b = Await ($d.GetSoftwareBitmapAsync()) ([Windows.Graphics.Imaging.SoftwareBitmap])
        $r = Await ($eng.RecognizeAsync($b)) ([Windows.Media.Ocr.OcrResult])
        $i = 0
        foreach ($l in $r.Lines) {
            foreach ($w in $l.Words) {
                $bb = $w.BoundingRect
                [Console]::Out.WriteLine(""W`t$i`t$([int]$bb.X)`t$([int]$bb.Y)`t$([int]$bb.Width)`t$([int]$bb.Height)`t"" + $w.Text)
            }
            $i++
        }
        $b.Dispose(); $s.Dispose()
    } catch {
        [Console]::Out.WriteLine(""ERR`t"" + $_.Exception.Message)
    }
    [Console]::Out.WriteLine(""END"")
    [Console]::Out.Flush()
}
";

        static bool Ensure(out string err)
        {
            err = null;
            if (p != null && !p.HasExited) return true;
            if (fails >= 3) { err = "글자 인식을 시작하지 못했어요. 프로그램을 다시 켜 보세요."; return false; }
            try
            {
                string dir = Path.Combine(Path.GetTempPath(), "KeyMacroPRO");
                Directory.CreateDirectory(dir);
                string ps1 = Path.Combine(dir, "ocr.ps1");
                File.WriteAllText(ps1, Script, new UTF8Encoding(true));
                string exe = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.System), @"WindowsPowerShell\v1.0\powershell.exe");
                if (!File.Exists(exe)) exe = "powershell.exe";
                var psi = new ProcessStartInfo(exe, "-NoProfile -NoLogo -NonInteractive -ExecutionPolicy Bypass -File \"" + ps1 + "\"")
                {
                    UseShellExecute = false, CreateNoWindow = true, WindowStyle = ProcessWindowStyle.Hidden,
                    RedirectStandardInput = true, RedirectStandardOutput = true, RedirectStandardError = true,
                    StandardOutputEncoding = Encoding.UTF8, StandardErrorEncoding = Encoding.UTF8
                };
                p = Process.Start(psi);
                p.ErrorDataReceived += (s, e) => { };
                p.BeginErrorReadLine();
                string first = ReadLine(20000);
                if (first == null) { Kill(); fails++; err = "글자 인식이 응답하지 않아요"; return false; }
                if (first.StartsWith("ERR"))
                {
                    Kill(); fails++;
                    string m = first.Length > 4 ? first.Substring(4) : "";
                    err = m.Contains("no OCR language") ? "윈도우에 글자 인식 언어(한국어/영어)가 없어요. 설정 → 시간 및 언어 → 언어에서 추가하세요." : "글자 인식 오류: " + m;
                    return false;
                }
                Lang = first.Length > 6 ? first.Substring(6).Trim() : "";
                fails = 0;
                return true;
            }
            catch (Exception ex) { Kill(); fails++; err = "글자 인식을 시작하지 못했어요: " + ex.Message; Log.Write("OCR 시작", ex); return false; }
        }

        static string ReadLine(int ms)
        {
            var t = Task.Run(() => p.StandardOutput.ReadLine());
            if (!t.Wait(ms)) return null;
            return t.Result;
        }

        static void Kill() { try { if (p != null && !p.HasExited) p.Kill(); } catch { } p = null; }

        public static void Shutdown()
        {
            lock (lk)
            {
                try { if (p != null && !p.HasExited) { p.StandardInput.WriteLine("QUIT"); p.StandardInput.Flush(); if (!p.WaitForExit(500)) p.Kill(); } } catch { }
                p = null;
            }
        }

        // 그림에서 단어들 읽기 (좌표는 그림 기준)
        public static List<Word> Read(Bitmap bmp, out string err)
        {
            var list = new List<Word>();
            lock (lk)
            {
                if (!Ensure(out err)) return list;
                try
                {
                    string f = Path.Combine(Path.GetTempPath(), "KeyMacroPRO", "ocr_in.png");
                    bmp.Save(f, System.Drawing.Imaging.ImageFormat.Png);
                    p.StandardInput.WriteLine(Convert.ToBase64String(Encoding.Unicode.GetBytes(f)));
                    p.StandardInput.Flush();
                    while (true)
                    {
                        string l = ReadLine(15000);
                        if (l == null) { Kill(); err = "글자 인식이 너무 오래 걸려서 멈췄어요"; break; }
                        if (l == "END") break;
                        if (l.StartsWith("ERR")) { err = "글자 인식 오류: " + (l.Length > 4 ? l.Substring(4) : ""); continue; }
                        if (!l.StartsWith("W\t")) continue;
                        var a = l.Split(new[] { '\t' }, 7);
                        if (a.Length < 7) continue;
                        list.Add(new Word { Line = int.Parse(a[1]), R = new Rectangle(int.Parse(a[2]), int.Parse(a[3]), int.Parse(a[4]), int.Parse(a[5])), Text = a[6] });
                    }
                }
                catch (Exception ex) { Kill(); err = "글자 인식 오류: " + ex.Message; }
            }
            return list;
        }

        // 화면 영역을 찍어서 읽기. 작은 영역은 두 배로 키워서 작은 글씨도 읽게. 좌표는 화면 기준
        public static List<Word> ReadScreen(Rectangle area, out string err)
        {
            using (var shot = Finder.Capture(area)) return ReadShot(shot, area.Location, out err);
        }

        // 찍어 둔 화면 그림 읽기 (origin = 그림 왼쪽 위의 화면 좌표)
        public static List<Word> ReadShot(Bitmap shot, Point origin, out string err)
        {
            double sc = (long)shot.Width * shot.Height <= 1200L * 800 ? 2.0 : 1.0;
            List<Word> words;
            if (sc == 1.0) words = Read(shot, out err);
            else
                using (var big = new Bitmap((int)(shot.Width * sc), (int)(shot.Height * sc)))
                {
                    using (var g = Graphics.FromImage(big)) { g.InterpolationMode = InterpolationMode.HighQualityBicubic; g.PixelOffsetMode = PixelOffsetMode.HighQuality; g.DrawImage(shot, 0, 0, big.Width, big.Height); }
                    words = Read(big, out err);
                }
            foreach (var w in words)
                w.R = new Rectangle(origin.X + (int)(w.R.X / sc), origin.Y + (int)(w.R.Y / sc), Math.Max(1, (int)(w.R.Width / sc)), Math.Max(1, (int)(w.R.Height / sc)));
            return words;
        }

        static string Norm(string s)
        {
            var sb = new StringBuilder();
            foreach (char c in s ?? "") if (!char.IsWhiteSpace(c)) sb.Append(char.ToLowerInvariant(c));
            return sb.ToString();
        }

        // 줄마다 띄어쓰기를 빼고 비교 (윈도우 글자 인식은 한글 단어 사이를 띄우기도 해서)
        public static bool Match(List<Word> words, string text, int mode, out Rectangle at)
        {
            at = Rectangle.Empty;
            string want = Norm(text);
            if (want.Length == 0) return false;
            var lines = new SortedDictionary<int, List<Word>>();
            foreach (var w in words) { List<Word> l; if (!lines.TryGetValue(w.Line, out l)) lines[w.Line] = l = new List<Word>(); l.Add(w); }
            foreach (var l in lines.Values)
            {
                var sb = new StringBuilder(); var owner = new List<int>();
                for (int k = 0; k < l.Count; k++) { string n = Norm(l[k].Text); sb.Append(n); for (int c = 0; c < n.Length; c++) owner.Add(k); }
                string all = sb.ToString();
                int idx = mode == 1 ? (all == want ? 0 : -1) : all.IndexOf(want, StringComparison.Ordinal);
                if (idx < 0) continue;
                int a = owner[idx], b = owner[idx + want.Length - 1];
                Rectangle r = l[a].R;
                for (int k = a + 1; k <= b; k++) r = Rectangle.Union(r, l[k].R);
                at = r;
                return true;
            }
            return false;
        }

        public static bool Find(Rectangle area, string text, int mode, out Point center, out string err)
        {
            center = Point.Empty;
            var words = ReadScreen(area, out err);
            Rectangle r;
            if (!Match(words, text, mode, out r)) return false;
            center = new Point(r.X + r.Width / 2, r.Y + r.Height / 2);
            return true;
        }

        public static string Text(List<Word> words)
        {
            var sb = new StringBuilder(); int line = -1;
            foreach (var w in words)
            {
                if (w.Line != line) { if (line >= 0) sb.Append("\r\n"); line = w.Line; }
                else sb.Append(' ');
                sb.Append(w.Text);
            }
            return sb.ToString();
        }
    }
}
