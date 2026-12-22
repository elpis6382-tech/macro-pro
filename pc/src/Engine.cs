using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Imaging;
using System.IO;
using System.Threading;
using System.Windows.Forms;

namespace KeyMacroPro
{
    // ===================== 입력 보내기 =====================
    static class Input
    {
        public static bool ScanMode = true;
        static readonly int Size = System.Runtime.InteropServices.Marshal.SizeOf(typeof(Native.INPUT));

        static bool IsExtended(int vk)
        {
            switch ((Keys)vk)
            {
                case Keys.Up: case Keys.Down: case Keys.Left: case Keys.Right:
                case Keys.Insert: case Keys.Delete: case Keys.Home: case Keys.End:
                case Keys.Prior: case Keys.Next: case Keys.RControlKey: case Keys.RMenu:
                case Keys.Divide: case Keys.NumLock: case Keys.LWin: case Keys.RWin: case Keys.Apps:
                case Keys.Snapshot:
                    return true;
            }
            return false;
        }

        public static void Key(int vk, bool down)
        {
            try
            {
                var inp = new Native.INPUT { type = Native.INPUT_KEYBOARD };
                ushort scan = (ushort)Native.MapVirtualKey((uint)vk, 0);
                int flags = down ? 0 : Native.KEYEVENTF_KEYUP;
                if (IsExtended(vk)) flags |= Native.KEYEVENTF_EXTENDEDKEY;
                if (ScanMode && scan != 0) { flags |= Native.KEYEVENTF_SCANCODE; inp.u.ki.wVk = 0; }
                else inp.u.ki.wVk = (ushort)vk;
                inp.u.ki.wScan = scan;
                inp.u.ki.dwFlags = flags;
                Native.SendInput(1, new[] { inp }, Size);
            }
            catch { }
        }

        public static void Char(char c)
        {
            try
            {
                var a = new Native.INPUT { type = Native.INPUT_KEYBOARD };
                a.u.ki.wScan = c; a.u.ki.dwFlags = Native.KEYEVENTF_UNICODE;
                var b = a; b.u.ki.dwFlags = Native.KEYEVENTF_UNICODE | Native.KEYEVENTF_KEYUP;
                Native.SendInput(2, new[] { a, b }, Size);
            }
            catch { }
        }

        // 진짜 마우스 이동처럼 보내기 (게임처럼 마우스 움직임을 직접 읽는 프로그램도 위치를 알아차리게) + 정확한 자리로 맞추기
        public static void MoveTo(int x, int y)
        {
            try
            {
                var vs = SystemInformation.VirtualScreen;
                var inp = new Native.INPUT { type = Native.INPUT_MOUSE };
                inp.u.mi.dx = (int)Math.Round((x - vs.Left) * 65535.0 / Math.Max(1, vs.Width - 1));
                inp.u.mi.dy = (int)Math.Round((y - vs.Top) * 65535.0 / Math.Max(1, vs.Height - 1));
                inp.u.mi.dwFlags = Native.MOUSEEVENTF_MOVE | 0x8000 /*ABSOLUTE*/ | 0x4000 /*VIRTUALDESK*/;
                Native.SendInput(1, new[] { inp }, Size);
            }
            catch { }
            try { Native.SetCursorPos(x, y); } catch { }
        }

        public static void Button(int btn, bool down)
        {
            int f = btn == 1 ? (down ? Native.MOUSEEVENTF_RIGHTDOWN : Native.MOUSEEVENTF_RIGHTUP)
                  : btn == 2 ? (down ? Native.MOUSEEVENTF_MIDDLEDOWN : Native.MOUSEEVENTF_MIDDLEUP)
                  : (down ? Native.MOUSEEVENTF_LEFTDOWN : Native.MOUSEEVENTF_LEFTUP);
            Mouse(f, 0);
        }

        public static void Wheel(int notches) { Mouse(Native.MOUSEEVENTF_WHEEL, notches * 120); }

        static void Mouse(int flags, int data)
        {
            try
            {
                var inp = new Native.INPUT { type = Native.INPUT_MOUSE };
                inp.u.mi.dwFlags = flags; inp.u.mi.mouseData = data;
                Native.SendInput(1, new[] { inp }, Size);
            }
            catch { }
        }
    }

    // ===================== 이미지 찾기 =====================
    static class Finder
    {
        class Tpl { public DateTime Time; public int W, H; public int[] Dx, Dy; public byte[] B, G, R; public int[] Sample; }
        static readonly Dictionary<string, Tpl> cache = new Dictionary<string, Tpl>();

        static Tpl Load(string path)
        {
            if (string.IsNullOrEmpty(path) || !File.Exists(path)) return null;
            var t = File.GetLastWriteTime(path);
            lock (cache)
            {
                Tpl c;
                if (cache.TryGetValue(path, out c) && c.Time == t) return c;
            }
            Bitmap bmp;
            using (var fs = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.ReadWrite))
            using (var tmp = Image.FromStream(fs)) bmp = new Bitmap(tmp);
            var tp = new Tpl { Time = t, W = bmp.Width, H = bmp.Height };
            var dx = new List<int>(); var dy = new List<int>(); var bb = new List<byte>(); var gg = new List<byte>(); var rr = new List<byte>();
            for (int y = 0; y < bmp.Height; y++)
                for (int x = 0; x < bmp.Width; x++)
                {
                    var px = bmp.GetPixel(x, y);
                    if (px.A < 128) continue; // 투명한 부분은 무시
                    dx.Add(x); dy.Add(y); bb.Add(px.B); gg.Add(px.G); rr.Add(px.R);
                }
            bmp.Dispose();
            tp.Dx = dx.ToArray(); tp.Dy = dy.ToArray(); tp.B = bb.ToArray(); tp.G = gg.ToArray(); tp.R = rr.ToArray();
            int n = tp.Dx.Length, s = Math.Min(n, 48);
            tp.Sample = new int[s];
            for (int i = 0; i < s; i++) tp.Sample[i] = (int)((long)i * n / s);
            // 가운데 픽셀부터 확인하도록 순서 섞기
            if (s > 2) { int mid = s / 2; int a0 = tp.Sample[0]; tp.Sample[0] = tp.Sample[mid]; tp.Sample[mid] = a0; }
            lock (cache) cache[path] = tp;
            return tp;
        }

        public static Rectangle Screen()
        {
            return SystemInformation.VirtualScreen;
        }

        public static Bitmap Capture(Rectangle r)
        {
            var b = new Bitmap(Math.Max(1, r.Width), Math.Max(1, r.Height), PixelFormat.Format32bppArgb);
            using (var g = Graphics.FromImage(b)) g.CopyFromScreen(r.X, r.Y, 0, 0, b.Size, CopyPixelOperation.SourceCopy);
            return b;
        }

        public static Rectangle Region(int x1, int y1, int x2, int y2)
        {
            if (x1 < 0 || y1 < 0 || x2 <= x1 || y2 <= y1) return Screen();
            return new Rectangle(x1, y1, x2 - x1, y2 - y1);
        }

        // 화면 영역에서 이미지 찾기. 찾으면 화면 좌표(가운데) 반환
        public static bool FindImage(string path, Rectangle area, int thrPct, int tol, out Point found)
        {
            found = Point.Empty;
            Tpl tp;
            try { tp = Load(path); } catch { return false; }
            if (tp == null || tp.Dx.Length == 0) return false;
            if (tp.W > area.Width || tp.H > area.Height) return false;
            using (var hay = Capture(area)) return FindIn(hay, area.Location, tp, thrPct, tol, out found);
        }

        // 이미 찍어 둔 화면에서 찾기 (그림 여러 장을 한 번 찍은 화면에서 찾을 때)
        public static bool FindImageIn(Bitmap hay, Point origin, string path, int thrPct, int tol, out Point found)
        {
            found = Point.Empty;
            Tpl tp;
            try { tp = Load(path); } catch { return false; }
            if (tp == null || tp.Dx.Length == 0) return false;
            if (tp.W > hay.Width || tp.H > hay.Height) return false;
            return FindIn(hay, origin, tp, thrPct, tol, out found);
        }

        public static bool Exists(string path) { try { var t = Load(path); return t != null && t.Dx.Length > 0; } catch { return false; } }
        public static Size SizeOf(string path) { try { var t = Load(path); return t == null ? Size.Empty : new Size(t.W, t.H); } catch { return Size.Empty; } }

        static unsafe bool FindIn(Bitmap hay, Point origin, Tpl tp, int thrPct, int tol, out Point found)
        {
            found = Point.Empty;
            var d = hay.LockBits(new Rectangle(0, 0, hay.Width, hay.Height), ImageLockMode.ReadOnly, PixelFormat.Format32bppArgb);
            try
            {
                byte* p0 = (byte*)d.Scan0; int stride = d.Stride;
                int n = tp.Dx.Length, sn = tp.Sample.Length;
                int sAllow = sn * (100 - thrPct) / 100, fAllow = n * (100 - thrPct) / 100;
                int maxY = hay.Height - tp.H, maxX = hay.Width - tp.W;
                for (int y = 0; y <= maxY; y++)
                    for (int x = 0; x <= maxX; x++)
                    {
                        int miss = 0; bool ok = true;
                        for (int k = 0; k < sn; k++)
                        {
                            int i = tp.Sample[k];
                            byte* q = p0 + (y + tp.Dy[i]) * stride + (x + tp.Dx[i]) * 4;
                            if (Math.Abs(q[0] - tp.B[i]) > tol || Math.Abs(q[1] - tp.G[i]) > tol || Math.Abs(q[2] - tp.R[i]) > tol)
                            { if (++miss > sAllow) { ok = false; break; } }
                        }
                        if (!ok) continue;
                        miss = 0;
                        for (int i = 0; i < n; i++)
                        {
                            byte* q = p0 + (y + tp.Dy[i]) * stride + (x + tp.Dx[i]) * 4;
                            if (Math.Abs(q[0] - tp.B[i]) > tol || Math.Abs(q[1] - tp.G[i]) > tol || Math.Abs(q[2] - tp.R[i]) > tol)
                            { if (++miss > fAllow) { ok = false; break; } }
                        }
                        if (!ok) continue;
                        found = new Point(origin.X + x + tp.W / 2, origin.Y + y + tp.H / 2);
                        return true;
                    }
            }
            finally { hay.UnlockBits(d); }
            return false;
        }

        // ---- 시험용: 설정과 상관없이 가장 비슷한 자리와 몇 % 맞는지 ----
        public class BestRes { public int Pct, Other; public Point At; public Size Size; }

        public static unsafe BestRes Best(Bitmap hay, Point origin, string path, int tol)
        {
            Tpl tp;
            try { tp = Load(path); } catch { return null; }
            if (tp == null || tp.Dx.Length == 0 || tp.W > hay.Width || tp.H > hay.Height) return null;
            var d = hay.LockBits(new Rectangle(0, 0, hay.Width, hay.Height), ImageLockMode.ReadOnly, PixelFormat.Format32bppArgb);
            try
            {
                byte* p0 = (byte*)d.Scan0; int stride = d.Stride;
                int n = tp.Dx.Length, sn = tp.Sample.Length;
                int maxY = hay.Height - tp.H, maxX = hay.Width - tp.W;
                // 1단계: 견본 점으로 서로 떨어진 후보 40곳 고르기
                const int K = 40;
                int[] cm = new int[K], cx = new int[K], cy = new int[K]; int cn = 0, worst = sn + 1;
                for (int y = 0; y <= maxY; y++)
                    for (int x = 0; x <= maxX; x++)
                    {
                        int lim = cn < K ? sn : worst - 1;
                        int miss = 0; bool ok = true;
                        for (int k = 0; k < sn; k++)
                        {
                            int i = tp.Sample[k];
                            byte* q = p0 + (y + tp.Dy[i]) * stride + (x + tp.Dx[i]) * 4;
                            if (Math.Abs(q[0] - tp.B[i]) > tol || Math.Abs(q[1] - tp.G[i]) > tol || Math.Abs(q[2] - tp.R[i]) > tol)
                            { if (++miss > lim) { ok = false; break; } }
                        }
                        if (!ok) continue;
                        int same = -1;
                        for (int i = 0; i < cn; i++) if (Math.Abs(cx[i] - x) <= 3 && Math.Abs(cy[i] - y) <= 3) { same = i; break; }
                        if (same >= 0) { if (miss < cm[same]) { cm[same] = miss; cx[same] = x; cy[same] = y; } }
                        else if (cn < K) { cm[cn] = miss; cx[cn] = x; cy[cn] = y; cn++; }
                        else { int wi = 0; for (int i = 1; i < K; i++) if (cm[i] > cm[wi]) wi = i; cm[wi] = miss; cx[wi] = x; cy[wi] = y; }
                        if (cn == K) { worst = 0; for (int i = 0; i < K; i++) worst = Math.Max(worst, cm[i]); }
                    }
                if (cn == 0) return null;
                // 2단계: 후보마다 전체 점으로 점수
                int[] sc = new int[cn];
                for (int c = 0; c < cn; c++)
                {
                    int miss = 0;
                    for (int i = 0; i < n; i++)
                    {
                        byte* q = p0 + (cy[c] + tp.Dy[i]) * stride + (cx[c] + tp.Dx[i]) * 4;
                        if (Math.Abs(q[0] - tp.B[i]) > tol || Math.Abs(q[1] - tp.G[i]) > tol || Math.Abs(q[2] - tp.R[i]) > tol) miss++;
                    }
                    sc[c] = (int)((long)(n - miss) * 100 / n);
                }
                int bi = 0; for (int c = 1; c < cn; c++) if (sc[c] > sc[bi]) bi = c;
                var b = new BestRes { Pct = sc[bi], At = new Point(origin.X + cx[bi] + tp.W / 2, origin.Y + cy[bi] + tp.H / 2), Size = new Size(tp.W, tp.H) };
                for (int c = 0; c < cn; c++)
                    if (c != bi && (Math.Abs(cx[c] - cx[bi]) >= tp.W / 2 || Math.Abs(cy[c] - cy[bi]) >= tp.H / 2)) b.Other = Math.Max(b.Other, sc[c]);
                return b;
            }
            finally { hay.UnlockBits(d); }
        }

        public static bool ColorNear(Color c, int rgb, int tol)
        {
            int r = (rgb >> 16) & 255, g = (rgb >> 8) & 255, b = rgb & 255;
            return Math.Abs(c.R - r) <= tol && Math.Abs(c.G - g) <= tol && Math.Abs(c.B - b) <= tol;
        }

        // 영역 안에서 색 찾기
        public static unsafe bool FindColor(Rectangle area, int rgb, int tol, out Point found)
        {
            found = Point.Empty;
            int r = (rgb >> 16) & 255, g = (rgb >> 8) & 255, b = rgb & 255;
            using (var hay = Capture(area))
            {
                var d = hay.LockBits(new Rectangle(0, 0, hay.Width, hay.Height), ImageLockMode.ReadOnly, PixelFormat.Format32bppArgb);
                try
                {
                    byte* p0 = (byte*)d.Scan0;
                    for (int y = 0; y < hay.Height; y++)
                    {
                        byte* q = p0 + y * d.Stride;
                        for (int x = 0; x < hay.Width; x++, q += 4)
                            if (Math.Abs(q[0] - b) <= tol && Math.Abs(q[1] - g) <= tol && Math.Abs(q[2] - r) <= tol)
                            { found = new Point(area.X + x, area.Y + y); return true; }
                    }
                }
                finally { hay.UnlockBits(d); }
            }
            return false;
        }
    }

    // ===================== 매크로 실행 =====================
    class Runner
    {
        public readonly Macro M;
        readonly Engine eng;
        readonly ManualResetEvent stopEv = new ManualResetEvent(false);
        Thread th;
        public volatile bool Alive;
        public string Now = "";
        static readonly Random rnd = new Random();
        int steps;
        // 실행 기록
        int resKind = -1; string resDetail = "", resShot = "";
        int finds, misses, passes;
        readonly Dictionary<Act, int> okCnt = new Dictionary<Act, int>(), failCnt = new Dictionary<Act, int>();
        bool ocrWarned;

        public Runner(Engine e, Macro m) { eng = e; M = m; }

        void End(int kind, string detail, bool shot)
        {
            if (resKind >= 0) return;
            resKind = kind; resDetail = detail ?? "";
            if (shot && eng.S.LogRuns) resShot = RunLog.Shot();
        }

        public void Start()
        {
            Alive = true;
            th = new Thread(Body) { IsBackground = true, Name = "macro" };
            th.SetApartmentState(ApartmentState.STA);
            th.Start();
        }

        public void Stop() { stopEv.Set(); }
        bool Stopped { get { return stopEv.WaitOne(0); } }

        int Scale(int ms) { return M.Speed <= 0 ? ms : (int)((long)ms * 100 / M.Speed); }
        bool Wait(int ms) { if (ms <= 0) return !Stopped; return !stopEv.WaitOne(ms); }
        bool WaitScaled(int ms) { return Wait(Scale(ms)); }

        void Body()
        {
            var started = DateTime.Now;
            try
            {
                int pass = 0;
                while (!Stopped)
                {
                    pass++; passes = pass;
                    if (!Exec(M.Acts, 0)) break;
                    if (M.Repeat > 0 && pass >= M.Repeat) break;
                    if (!WaitScaled(Math.Max(1, M.RepeatDelay))) break;
                }
            }
            catch (Exception ex) { End(3, "오류: " + ex.Message, true); eng.Note("오류: " + M.Name + " - " + ex.Message); Log.Write("매크로 실행 (" + M.Name + ")", ex); }
            finally
            {
                if (resKind < 0) { if (Stopped) End(1, "", false); else End(0, "", false); }
                try
                {
                    if (eng.S.LogRuns)
                        RunLog.Add(new RunRec
                        {
                            At = started.ToString("yyyy-MM-dd HH:mm:ss"), Name = M.Name, Kind = 0,
                            Sec = (DateTime.Now - started).TotalSeconds, Passes = passes, Finds = finds, Misses = misses,
                            Res = resKind, Detail = resDetail, Shot = resShot
                        });
                }
                catch { }
                try { eng.EndAlert("「" + M.Name + "」", resKind, resDetail, (DateTime.Now - started).TotalSeconds, passes); } catch { }
                Alive = false;
                eng.Finished(this);
            }
        }

        bool WindowOk()
        {
            if (string.IsNullOrEmpty(M.OnlyWindow)) return true;
            string w = M.OnlyWindow.ToLowerInvariant();
            while (!Native.ForegroundTitle().ToLowerInvariant().Contains(w))
            {
                Now = "창 기다리는 중";
                if (!Wait(150)) return false;
            }
            return true;
        }

        // false 반환 = 매크로 정지
        bool Exec(List<Act> acts, int depth)
        {
            var labels = new Dictionary<string, int>();
            for (int i = 0; i < acts.Count; i++)
                if (acts[i].Type == T.Label && !string.IsNullOrEmpty(acts[i].Label) && !labels.ContainsKey(acts[i].Label))
                    labels[acts[i].Label] = i;
            var loops = new Stack<int[]>();

            for (int i = 0; i < acts.Count; i++)
            {
                if (Stopped) return false;
                var a = acts[i];
                if (a.Off) continue;
                if (!WindowOk()) return false;
                if (++steps % 500 == 0) Thread.Sleep(1);
                Now = (i + 1) + ". " + T.Name(a.Type);
                eng.Step(this, i);

                int res = -1; // -1 결과 없음, 1 성공, 0 실패
                switch (a.Type)
                {
                    case T.Key: if (!DoKey(a)) return false; break;
                    case T.Text: if (!DoText(a)) return false; break;
                    case T.Click: if (!DoClick(a)) return false; break;
                    case T.Move:
                        if (!SmoothMove(a.X, a.Y, Scale(a.Ms))) return false;
                        break;
                    case T.Drag:
                        if (a.X >= 0) Input.MoveTo(a.X, a.Y);
                        if (!Wait(30)) return false;
                        Input.Button(a.Btn, true);
                        if (!Wait(40)) return false;
                        if (!SmoothMove(a.X2, a.Y2, Math.Max(80, Scale(a.Ms)))) { Input.Button(a.Btn, false); return false; }
                        if (!Wait(40)) { Input.Button(a.Btn, false); return false; }
                        Input.Button(a.Btn, false);
                        break;
                    case T.Wheel:
                        if (a.X >= 0) Input.MoveTo(a.X, a.Y);
                        Input.Wheel(a.Count);
                        break;
                    case T.Delay:
                        {
                            int ms = a.Ms + (a.RandMs > 0 ? rnd.Next(a.RandMs + 1) : 0);
                            Now = (i + 1) + ". 대기 " + ms + "ms";
                            if (!WaitScaled(ms)) return false;
                        }
                        break;
                    case T.Color: res = DoColor(a) ? 1 : 0; if (Stopped) return false; break;
                    case T.Image: res = DoImage(a) ? 1 : 0; if (Stopped) return false; break;
                    case T.Ocr: res = DoOcr(a) ? 1 : 0; if (Stopped) return false; break;
                    case T.Window: res = DoWindow(a) ? 1 : 0; if (Stopped) return false; break;
                    case T.LoopStart:
                        if (loops.Count > 0 && loops.Peek()[0] == i) loops.Pop();
                        loops.Push(new[] { i, a.Count <= 0 ? -1 : a.Count });
                        break;
                    case T.LoopEnd:
                        if (loops.Count > 0)
                        {
                            var top = loops.Peek();
                            if (top[1] == -1) { i = top[0]; }
                            else { top[1]--; if (top[1] > 0) i = top[0]; else loops.Pop(); }
                        }
                        break;
                    case T.Goto:
                        {
                            int j;
                            if (labels.TryGetValue(a.Label ?? "", out j)) i = j;
                            else { End(3, (i + 1) + "번 줄: 라벨 「" + (a.Label ?? "") + "」이 없어요", false); eng.Note("「" + M.Name + "」: 라벨 「" + (a.Label ?? "") + "」을 못 찾아서 멈췄어요."); return false; }
                        }
                        break;
                    case T.Call:
                        {
                            var sub = eng.FindMacro(a.Text);
                            if (sub != null && sub != M && depth < 6) { if (!Exec(sub.Acts, depth + 1)) return false; }
                        }
                        break;
                    case T.Run:
                        try
                        {
                            var psi = new ProcessStartInfo(a.Path) { UseShellExecute = true };
                            if (!string.IsNullOrEmpty(a.Text)) psi.Arguments = a.Text;
                            Process.Start(psi);
                        }
                        catch (Exception ex) { eng.Note("프로그램 실행 실패: " + ex.Message); }
                        break;
                    case T.Sound:
                        try { if (a.Mode == 0) Native.Beep(Math.Max(200, a.Count > 37 ? a.Count : 880), 150); else System.Media.SystemSounds.Asterisk.Play(); } catch { }
                        if (!string.IsNullOrEmpty(a.Text)) eng.Note(a.Text);
                        break;
                    case T.BgKey: DoBgKey(a); break;
                    case T.BgClick: DoBgClick(a); break;
                    case T.Stop: End(0, (i + 1) + "번 줄 「매크로 정지」에서 끝남", false); return false;
                }

                if (res >= 0)
                {
                    int act = res == 1 ? a.OkDo : a.FailDo;
                    string lb = res == 1 ? a.OkLabel : a.FailLabel;
                    // 횟수 조건: 찾은 횟수(누적) / 연속으로 못 찾은 횟수가 정한 만큼 돼야 위 동작
                    string cnt = "";
                    if (res == 1)
                    {
                        finds++; failCnt[a] = 0;
                        int c; okCnt.TryGetValue(a, out c); c++;
                        if (act != 0 && a.OkN > 1) { if (c < a.OkN) { act = 0; okCnt[a] = c; } else { okCnt[a] = 0; cnt = " (" + a.OkN + "번째)"; } }
                        else okCnt[a] = c;
                    }
                    else
                    {
                        misses++;
                        int c; failCnt.TryGetValue(a, out c); c++;
                        if (act != 0 && a.FailN > 1) { if (c < a.FailN) { act = 0; failCnt[a] = c; } else { failCnt[a] = 0; cnt = " (" + a.FailN + "번 연속)"; } }
                        else failCnt[a] = c;
                    }
                    if (act == 2)
                    {
                        string what = a.Type == T.Image ? "그림을" : a.Type == T.Color ? "색을" : a.Type == T.Window ? "창을" : a.Type == T.Ocr ? "글자를" : "조건을";
                        End(2, (i + 1) + "번 줄 「" + T.Name(a.Type) + "」: " + what + " " + (res == 1 ? "찾아서" : "못 찾아서") + cnt + " 멈춤", res == 0);
                        eng.Note("「" + M.Name + "」: " + what + " " + (res == 1 ? "찾아서" : "못 찾아서") + cnt + " 멈췄어요 (" + (i + 1) + "번 줄 설정)");
                        return false;
                    }
                    if (act == 1)
                    {
                        int j;
                        // 라벨을 안 골랐으면 이 매크로의 첫 라벨로
                        if (string.IsNullOrEmpty(lb)) lb = FirstLabel(acts);
                        if (lb != null && labels.TryGetValue(lb, out j)) i = j;
                        else { End(3, (i + 1) + "번 줄: 이동할 라벨 「" + (lb ?? "") + "」이 없어요", false); eng.Note("「" + M.Name + "」: 이동할 라벨 「" + (lb ?? "") + "」을 못 찾아서 멈췄어요. 동작을 다시 확인해 주세요."); return false; }
                    }
                }
            }
            return true;
        }

        static string FirstLabel(List<Act> acts)
        {
            foreach (var x in acts) if (x.Type == T.Label && !string.IsNullOrEmpty(x.Label)) return x.Label;
            return null;
        }

        void Mods(Act a, bool down)
        {
            if (down)
            {
                if (a.Ctrl) Input.Key((int)Keys.ControlKey, true);
                if (a.Shift) Input.Key((int)Keys.ShiftKey, true);
                if (a.Alt) Input.Key((int)Keys.Menu, true);
                if (a.Win) Input.Key((int)Keys.LWin, true);
            }
            else
            {
                if (a.Win) Input.Key((int)Keys.LWin, false);
                if (a.Alt) Input.Key((int)Keys.Menu, false);
                if (a.Shift) Input.Key((int)Keys.ShiftKey, false);
                if (a.Ctrl) Input.Key((int)Keys.ControlKey, false);
            }
        }

        bool DoKey(Act a)
        {
            if (a.Vk == 0) return true;
            int n = Math.Max(1, a.Count);
            for (int k = 0; k < n; k++)
            {
                if (a.Mode == 1) { Mods(a, true); Input.Key(a.Vk, true); }
                else if (a.Mode == 2) { Input.Key(a.Vk, false); Mods(a, false); }
                else
                {
                    Mods(a, true);
                    Input.Key(a.Vk, true);
                    int hold = Math.Max(15, a.Ms > 0 && a.Ms < 100000 ? a.Ms : 30);
                    bool ok = Wait(hold);
                    Input.Key(a.Vk, false);
                    Mods(a, false);
                    if (!ok) return false;
                }
                if (k < n - 1 && !WaitScaled(40)) return false;
            }
            return true;
        }

        bool DoText(Act a)
        {
            string s = a.Text ?? "";
            if (a.Mode == 1)
            {
                try { Clipboard.SetText(s.Length == 0 ? " " : s); } catch { }
                if (!Wait(40)) return false;
                Input.Key((int)Keys.ControlKey, true); Input.Key((int)Keys.V, true);
                Wait(20);
                Input.Key((int)Keys.V, false); Input.Key((int)Keys.ControlKey, false);
                return Wait(30);
            }
            foreach (char c in s)
            {
                if (c == '\r') continue;
                if (c == '\n') { Input.Key((int)Keys.Enter, true); Input.Key((int)Keys.Enter, false); }
                else Input.Char(c);
                if (!Wait(Math.Max(1, Scale(8)))) return false;
            }
            return true;
        }

        bool DoClick(Act a)
        {
            if (a.X >= 0 && a.Y >= 0) { Input.MoveTo(a.X, a.Y); if (!Wait(25)) return false; }
            int n = Math.Max(1, a.Count);
            for (int k = 0; k < n; k++)
            {
                if (a.Mode == 1) Input.Button(a.Btn, true);
                else if (a.Mode == 2) Input.Button(a.Btn, false);
                else
                {
                    int times = a.Mode == 3 ? 2 : 1;
                    for (int t = 0; t < times; t++)
                    {
                        Input.Button(a.Btn, true);
                        bool ok = Wait(25);
                        Input.Button(a.Btn, false);
                        if (!ok) return false;
                        if (t < times - 1 && !Wait(60)) return false;
                    }
                }
                if (k < n - 1 && !WaitScaled(Math.Max(10, a.Ms))) return false;
            }
            return true;
        }

        bool SmoothMove(int x, int y, int ms)
        {
            if (x < 0 || y < 0) return true;
            if (ms <= 15) { Input.MoveTo(x, y); return true; }
            var s = Native.Cursor();
            int steps = Math.Max(2, ms / 10);
            for (int k = 1; k <= steps; k++)
            {
                double t = (double)k / steps; t = t * t * (3 - 2 * t);
                Input.MoveTo((int)(s.X + (x - s.X) * t), (int)(s.Y + (y - s.Y) * t));
                if (!Wait(ms / steps)) return false;
            }
            return true;
        }

        void ClickAt(Act a, Point p)
        {
            Input.MoveTo(p.X + a.OffX, p.Y + a.OffY);
            Wait(20);
            Input.Button(a.Btn, true); Wait(25); Input.Button(a.Btn, false);
            if (a.Mode == 3) { Wait(60); Input.Button(a.Btn, true); Wait(25); Input.Button(a.Btn, false); }
        }

        bool Poll(int timeout, Func<bool> check)
        {
            var sw = Stopwatch.StartNew();
            while (true)
            {
                if (check()) return true;
                if (timeout <= 0 || sw.ElapsedMilliseconds >= timeout) return false;
                if (!Wait(timeout > 2000 ? 100 : 50)) return false;
            }
        }

        bool DoColor(Act a)
        {
            Point found = Point.Empty;
            bool region = a.RX1 >= 0 && a.RX2 > a.RX1;
            bool ok = Poll(a.Timeout, () =>
            {
                if (region) return Finder.FindColor(Finder.Region(a.RX1, a.RY1, a.RX2, a.RY2), a.Rgb, a.Tol, out found);
                found = new Point(a.X, a.Y);
                return Finder.ColorNear(Native.PixelAt(a.X, a.Y), a.Rgb, a.Tol);
            });
            if (ok && a.ClickFound) ClickAt(a, found);
            return ok;
        }

        bool DoImage(Act a)
        {
            Point found = Point.Empty;
            var area = Finder.Region(a.RX1, a.RY1, a.RX2, a.RY2);
            var imgs = a.Imgs();
            // 그림이 여러 장이면 화면을 한 번 찍고 앞 그림부터 찾아서 하나라도 보이면 찾은 것
            bool ok = Poll(a.Timeout, () =>
            {
                if (imgs.Count <= 1) return imgs.Count == 1 && Finder.FindImage(imgs[0], area, a.Thr, a.Tol, out found);
                using (var hay = Finder.Capture(area))
                    foreach (var p in imgs) if (Finder.FindImageIn(hay, area.Location, p, a.Thr, a.Tol, out found)) return true;
                return false;
            });
            if (ok)
            {
                eng.LastFound = found;
                if (a.ClickFound) ClickAt(a, found);
            }
            return ok;
        }

        bool DoOcr(Act a)
        {
            Point found = Point.Empty; string err = null;
            var area = Finder.Region(a.RX1, a.RY1, a.RX2, a.RY2);
            bool ok = Poll(a.Timeout, () => { Point f; string e; bool r = Ocr.Find(area, a.Text, a.Match, out f, out e); found = f; if (e != null) err = e; return r; });
            if (err != null && !ocrWarned) { ocrWarned = true; eng.Note("「" + M.Name + "」 글자 찾기: " + err); }
            if (ok)
            {
                eng.LastFound = found;
                if (a.ClickFound) ClickAt(a, found);
            }
            return ok;
        }

        bool DoWindow(Act a)
        {
            IntPtr h = IntPtr.Zero;
            bool ok = Poll(a.Timeout, () => { h = Native.FindWindowByTitle(a.Win2); return h != IntPtr.Zero; });
            if (ok && a.Mode == 0)
            {
                try { if (Native.IsIconic(h)) Native.ShowWindow(h, 9); Native.SetForegroundWindow(h); } catch { }
                Wait(80);
            }
            return ok;
        }

        void DoBgKey(Act a)
        {
            IntPtr h = Native.FindWindowByTitle(a.Win2);
            if (h == IntPtr.Zero) { eng.Note("창을 못 찾았어요: " + a.Win2); return; }
            int scan = (int)Native.MapVirtualKey((uint)a.Vk, 0);
            IntPtr down = (IntPtr)(1 | (scan << 16)), up = (IntPtr)unchecked((int)(1 | (scan << 16) | 0xC0000000));
            int n = Math.Max(1, a.Count);
            for (int k = 0; k < n; k++)
            {
                if (a.Mode != 2) Native.PostMessage(h, Native.WM_KEYDOWN, (IntPtr)a.Vk, down);
                if (a.Mode == 0) { Wait(30); Native.PostMessage(h, Native.WM_KEYUP, (IntPtr)a.Vk, up); }
                if (a.Mode == 2) Native.PostMessage(h, Native.WM_KEYUP, (IntPtr)a.Vk, up);
                if (k < n - 1) Wait(40);
            }
        }

        void DoBgClick(Act a)
        {
            IntPtr h = Native.FindWindowByTitle(a.Win2);
            if (h == IntPtr.Zero) { eng.Note("창을 못 찾았어요: " + a.Win2); return; }
            IntPtr lp = (IntPtr)((Math.Max(0, a.Y) << 16) | (Math.Max(0, a.X) & 0xFFFF));
            int dn = a.Btn == 1 ? Native.WM_RBUTTONDOWN : a.Btn == 2 ? Native.WM_MBUTTONDOWN : Native.WM_LBUTTONDOWN;
            int upm = dn + 1;
            int n = Math.Max(1, a.Count);
            for (int k = 0; k < n; k++)
            {
                Native.PostMessage(h, Native.WM_MOUSEMOVE, IntPtr.Zero, lp);
                Native.PostMessage(h, dn, (IntPtr)(a.Btn == 1 ? 2 : a.Btn == 2 ? 0x10 : 1), lp);
                Wait(30);
                Native.PostMessage(h, upm, IntPtr.Zero, lp);
                if (k < n - 1) Wait(60);
            }
        }
    }

    // ===================== 연타 =====================
    class AutoClicker
    {
        readonly Engine eng;
        Thread th;
        ManualResetEvent stopEv;
        public volatile bool On;
        public long Done;
        static readonly Random rnd = new Random();
        public AutoClicker(Engine e) { eng = e; }

        public void Toggle() { if (On) Stop(); else Start(); }

        public void Start()
        {
            if (On) return;
            var s = eng.S;
            stopEv = new ManualResetEvent(false);
            On = true; Done = 0;
            th = new Thread(() =>
            {
                try
                {
                    while (!stopEv.WaitOne(0))
                    {
                        if (s.AcKind == 0)
                        {
                            if (s.AcFixed) Input.MoveTo(s.AcX, s.AcY);
                            Input.Button(s.AcBtn, true); Thread.Sleep(10); Input.Button(s.AcBtn, false);
                        }
                        else { Input.Key(s.AcVk, true); Thread.Sleep(15); Input.Key(s.AcVk, false); }
                        Done++;
                        if (s.AcCount > 0 && Done >= s.AcCount) break;
                        int ms = Math.Max(1, s.AcInterval + (s.AcRand > 0 ? rnd.Next(s.AcRand + 1) : 0));
                        if (stopEv.WaitOne(ms)) break;
                    }
                }
                catch { }
                On = false;
                eng.Changed();
            }) { IsBackground = true };
            th.Start();
            eng.Changed();
        }

        public void Stop() { if (stopEv != null) stopEv.Set(); }
    }

    // ===================== 녹화 =====================
    class Recorder
    {
        class Ev { public int Time; public Act A; }
        readonly List<Ev> evs = new List<Ev>();
        readonly HashSet<int> down = new HashSet<int>();
        public bool On;
        int lastMove;
        public Macro Target;
        readonly Engine eng;
        public Recorder(Engine e) { eng = e; }

        public void Start(Macro m) { evs.Clear(); down.Clear(); Target = m; On = true; }

        public void Key(int vk, bool isDown, int time)
        {
            if (!On) return;
            if (vk == eng.S.RecVk || vk == eng.S.StopVk) return;
            if (isDown) { if (down.Contains(vk)) return; down.Add(vk); }
            else { if (!down.Contains(vk)) return; down.Remove(vk); }
            evs.Add(new Ev { Time = time, A = new Act { Type = T.Key, Vk = vk, Mode = isDown ? 1 : 2 } });
        }

        public void Mouse(int msg, int x, int y, int data, int time)
        {
            if (!On) return;
            if (msg == Native.WM_MOUSEMOVE)
            {
                if (!eng.S.RecMove || time - lastMove < 25) return;
                lastMove = time;
                evs.Add(new Ev { Time = time, A = new Act { Type = T.Move, X = x, Y = y, Ms = 0 } });
                return;
            }
            Act a = null;
            switch (msg)
            {
                case Native.WM_LBUTTONDOWN: a = new Act { Type = T.Click, Btn = 0, Mode = 1 }; break;
                case Native.WM_LBUTTONUP: a = new Act { Type = T.Click, Btn = 0, Mode = 2 }; break;
                case Native.WM_RBUTTONDOWN: a = new Act { Type = T.Click, Btn = 1, Mode = 1 }; break;
                case Native.WM_RBUTTONUP: a = new Act { Type = T.Click, Btn = 1, Mode = 2 }; break;
                case Native.WM_MBUTTONDOWN: a = new Act { Type = T.Click, Btn = 2, Mode = 1 }; break;
                case Native.WM_MBUTTONUP: a = new Act { Type = T.Click, Btn = 2, Mode = 2 }; break;
                case Native.WM_MOUSEWHEEL: a = new Act { Type = T.Wheel, Count = ((short)((data >> 16) & 0xFFFF)) / 120 }; break;
            }
            if (a == null) return;
            if (a.Type == T.Click)
            {
                int key = -1 - a.Btn;
                if (a.Mode == 1) down.Add(key);
                else { if (!down.Contains(key)) return; down.Remove(key); }
            }
            a.X = x; a.Y = y;
            evs.Add(new Ev { Time = time, A = a });
        }

        public List<Act> Finish()
        {
            On = false;
            var s = eng.S;
            var raw = new List<Act>();
            int last = evs.Count > 0 ? evs[0].Time : 0;
            foreach (var e in evs)
            {
                int d = e.Time - last; last = e.Time;
                if (raw.Count > 0)
                {
                    if (s.RecDelay) { if (d >= 10) raw.Add(new Act { Type = T.Delay, Ms = d }); }
                    else if (s.RecFixedDelay > 0) raw.Add(new Act { Type = T.Delay, Ms = s.RecFixedDelay });
                }
                raw.Add(e.A);
            }
            // 눌렀다 바로 뗀 것은 한 줄로 합치기
            var outl = new List<Act>();
            for (int i = 0; i < raw.Count; i++)
            {
                var a = raw[i];
                if (a.Mode == 1 && (a.Type == T.Key || a.Type == T.Click))
                {
                    int j = i + 1, gap = 0;
                    if (j < raw.Count && raw[j].Type == T.Delay) { gap = raw[j].Ms; j++; }
                    if (j < raw.Count && raw[j].Type == a.Type && raw[j].Mode == 2 &&
                        (a.Type == T.Key ? raw[j].Vk == a.Vk : raw[j].Btn == a.Btn && Math.Abs(raw[j].X - a.X) <= 3 && Math.Abs(raw[j].Y - a.Y) <= 3)
                        && gap < (a.Type == T.Key ? 180 : 300))
                    {
                        var m = a.Clone(); m.Mode = 0; if (a.Type == T.Key) m.Ms = Math.Max(30, gap);
                        else m.Ms = 100;
                        outl.Add(m); i = j; continue;
                    }
                }
                outl.Add(a);
            }
            return outl;
        }
    }

    // ===================== 엔진 =====================
    class Engine
    {
        public Store St;
        public Settings S { get { return St.Settings; } }
        readonly Dictionary<Macro, Runner> run = new Dictionary<Macro, Runner>();
        public readonly AutoClicker Clicker;
        public readonly Recorder Rec;
        public readonly TargetRunner Targets;
        public event Action OnChanged;
        public event Action<string> OnNote;
        public event Action<Macro, int> OnStep;
        public Point LastFound;
        Thread watcher;
        readonly Dictionary<Macro, DateTime> lastTrig = new Dictionary<Macro, DateTime>();

        public Engine(Store st)
        {
            St = st;
            Clicker = new AutoClicker(this);
            Rec = new Recorder(this);
            Targets = new TargetRunner(this);
            watcher = new Thread(Watch) { IsBackground = true };
            watcher.Start();
        }

        public void Changed() { var h = OnChanged; if (h != null) h(); }
        public void Note(string s) { var h = OnNote; if (h != null) h(s); }

        // 멈추면 알림: kind 0 끝까지 1 직접 멈춤 2 조건으로 멈춤 3 문제
        public event Action<string, string> OnAlert;
        public void EndAlert(string what, int kind, string detail, double sec, int passes)
        {
            int mode = S.NotifyEnd;
            if (mode <= 0 || kind == 1 || (kind == 0 && mode < 2)) return;
            string head = kind == 0 ? "끝까지 다 돌았어요" : kind == 2 ? "조건 때문에 멈췄어요" : "문제가 생겨 멈췄어요";
            string d = (detail ?? "").Split('\n')[0].Trim();
            var ts = TimeSpan.FromSeconds(Math.Max(0, sec));
            string dur = ts.TotalHours >= 1 ? (int)ts.TotalHours + "시간 " + ts.Minutes + "분" : ts.TotalMinutes >= 1 ? (int)ts.TotalMinutes + "분 " + ts.Seconds + "초" : ts.Seconds + "초";
            var h = OnAlert; if (h != null) h(what + " " + head, (d.Length > 0 ? d + " · " : "") + dur + " · " + passes + "회");
        }
        public void Step(Runner r, int i) { var h = OnStep; if (h != null) h(r.M, i); }

        public Macro FindMacro(string name)
        {
            foreach (var m in St.Macros) if (m.Name == name) return m;
            return null;
        }

        public bool IsRunning(Macro m) { lock (run) { Runner r; return run.TryGetValue(m, out r) && r.Alive; } }
        public Runner RunnerOf(Macro m) { lock (run) { Runner r; return run.TryGetValue(m, out r) ? r : null; } }
        public List<Runner> Running() { lock (run) return new List<Runner>(run.Values); }
        public bool AnyRunning { get { lock (run) { foreach (var r in run.Values) if (r.Alive) return true; } return Clicker.On || Targets.On; } }

        public void Start(Macro m)
        {
            if (m == null || m.Acts.Count == 0) return;
            lock (run)
            {
                Runner r;
                if (run.TryGetValue(m, out r) && r.Alive) return;
                if (!m.Together)
                    foreach (var o in run.Values) if (o.Alive && !o.M.Together) o.Stop();
                r = new Runner(this, m);
                run[m] = r;
                r.Start();
            }
            Changed();
        }

        public void Stop(Macro m)
        {
            lock (run) { Runner r; if (run.TryGetValue(m, out r)) r.Stop(); }
        }

        public void Toggle(Macro m) { if (IsRunning(m)) Stop(m); else Start(m); }

        public void Restart(Macro m)
        {
            Runner r = RunnerOf(m);
            if (r != null && r.Alive)
            {
                r.Stop();
                ThreadPool.QueueUserWorkItem(_ =>
                {
                    try
                    {
                        for (int k = 0; k < 100 && r.Alive; k++) Thread.Sleep(10);
                        Start(m);
                    }
                    catch { }
                });
            }
            else Start(m);
        }

        public void StopAll()
        {
            lock (run) foreach (var r in run.Values) r.Stop();
            Clicker.Stop();
            Targets.Stop();
            // 혹시 눌린 채로 남은 키·버튼 풀기
            ThreadPool.QueueUserWorkItem(_ =>
            {
                try
                {
                    Thread.Sleep(60);
                    foreach (var k in new[] { Keys.ControlKey, Keys.ShiftKey, Keys.Menu, Keys.LWin })
                        if ((Native.GetAsyncKeyState((int)k) & 0x8000) != 0) Input.Key((int)k, false);
                }
                catch { }
            });
        }

        public void Finished(Runner r)
        {
            lock (run) { Runner cur; if (run.TryGetValue(r.M, out cur) && cur == r) run.Remove(r.M); }
            lock (lastTrig) lastTrig[r.M] = DateTime.Now;
            Changed();
        }

        void Watch()
        {
            int tick = 0;
            while (true)
            {
                Thread.Sleep(250);
                tick++;
                if (!S.Watch) continue;
                List<Macro> list;
                try { list = new List<Macro>(St.Macros); } catch { continue; }
                foreach (var m in list)
                {
                    if (!m.Enabled || m.Trig == 0 || IsRunning(m)) continue;
                    DateTime lt;
                    lock (lastTrig) { if (!lastTrig.TryGetValue(m, out lt)) lt = DateTime.MinValue; }
                    try
                    {
                        if (m.Trig == 1)
                        {
                            var now = DateTime.Now;
                            if (now.ToString("HH:mm") == (m.TrigTime ?? "").Trim() && (now - lt).TotalSeconds > 61)
                            { lock (lastTrig) lastTrig[m] = now; Note("⏰ 예약 시작: " + m.Name); Start(m); }
                        }
                        else if (m.Trig == 2)
                        {
                            if ((DateTime.Now - lt).TotalMilliseconds < 1000) continue;
                            if (Finder.ColorNear(Native.PixelAt(m.TX, m.TY), m.TRgb, m.TTol))
                            { lock (lastTrig) lastTrig[m] = DateTime.Now; Start(m); }
                        }
                        else if (m.Trig == 3)
                        {
                            if (tick % 4 != 0 || (DateTime.Now - lt).TotalMilliseconds < 1500) continue;
                            Point p;
                            if (Finder.FindImage(m.TPath, Finder.Screen(), m.TThr, 30, out p))
                            { lock (lastTrig) lastTrig[m] = DateTime.Now; Start(m); }
                        }
                    }
                    catch { }
                }
            }
        }
    }
}
