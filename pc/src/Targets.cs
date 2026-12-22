using System;
using System.Collections.Generic;
using System.Drawing;
using System.Threading;

namespace KeyMacroPro
{
    // 화면 위 과녁 하나 (폰 버전의 번호 과녁과 같음)
    public class Tgt
    {
        public int Kind;              // 0 클릭 1 스와이프(드래그)
        public int X, Y, X2, Y2;
        public int Btn;               // 0 왼쪽 1 오른쪽 2 가운데
        public int Mode;              // 클릭: 0 한 번 1 더블 2 길게
        public int Count = 1;         // 이 과녁에서 누를 횟수
        public int Hold = 0;          // 길게 누르는 시간 ms (0 = 기본 600)
        public int Ms = 300;          // 스와이프 시간
        public int Wait = 0;          // 다음 과녁까지 ms (0 = 기본 간격)
        public bool Off;

        public Tgt Clone() { return (Tgt)MemberwiseClone(); }

        public string Desc()
        {
            if (Kind == 1) return "스와이프 " + Ms + "ms";
            string b = Btn == 1 ? "오른쪽 " : Btn == 2 ? "가운데 " : "";
            string m = Mode == 1 ? "더블클릭" : Mode == 2 ? "길게 " + (Hold > 0 ? Hold : 600) + "ms" : "클릭";
            return b + m + (Count > 1 ? " ×" + Count : "");
        }
    }

    public class TSet
    {
        public string Name = "";
        public List<Tgt> Tgts = new List<Tgt>();
        public string Saved = "";
    }

    static class Tgts
    {
        public static List<Tgt> Copy(List<Tgt> l)
        {
            var r = new List<Tgt>();
            if (l != null) foreach (var t in l) r.Add(t.Clone());
            return r;
        }

        // 녹화한 누르기들을 과녁으로 바꾸기
        public class Press { public int Btn, X, Y, X2, Y2, Down, Up; public List<Point> Path; }

        public static List<Tgt> FromPresses(List<Press> ps)
        {
            var r = new List<Tgt>();
            Press prev = null; Tgt prevT = null;
            foreach (var p in ps)
            {
                int dx = p.X2 - p.X, dy = p.Y2 - p.Y;
                bool moved = dx * dx + dy * dy > 14 * 14;
                int held = Math.Max(0, p.Up - p.Down);
                // 같은 곳을 빠르게 두 번 → 더블클릭
                if (!moved && prev != null && prevT != null && prevT.Kind == 0 && prevT.Mode == 0 && prevT.Count == 1 && prev.Btn == p.Btn &&
                    Math.Abs(prev.X - p.X) <= 8 && Math.Abs(prev.Y - p.Y) <= 8 && p.Down - prev.Up < 350)
                {
                    prevT.Mode = 1; prev = p; prevT.Wait = 0; continue;
                }
                if (prevT != null) prevT.Wait = Math.Max(10, p.Down - prev.Up);
                var t = new Tgt { X = p.X, Y = p.Y, Btn = p.Btn };
                if (moved) { t.Kind = 1; t.X2 = p.X2; t.Y2 = p.Y2; t.Ms = Math.Max(50, Math.Min(10000, held)); }
                else if (held >= 450) { t.Mode = 2; t.Hold = held; }
                r.Add(t);
                prev = p; prevT = t;
            }
            return r;
        }
    }

    // 과녁 차례대로 누르기
    class TargetRunner
    {
        readonly Engine eng;
        Thread th;
        ManualResetEvent stopEv;
        public volatile bool On;
        public volatile int Cur = -1;
        public volatile bool Paused;
        public int Loops, Total;
        DateTime pauseAt; double pausedMs;
        public DateTime Started;
        static readonly Random rnd = new Random();
        public event Action<bool> RunChanged;   // 시작/끝 (UI가 과녁을 클릭 통과로 바꿈)

        public TargetRunner(Engine e) { eng = e; }

        public void Toggle(List<Tgt> list) { if (On) Stop(); else Start(list); }

        public void Start(List<Tgt> list)
        {
            if (On) return;
            var tg = new List<Tgt>();
            foreach (var t in list) if (!t.Off) tg.Add(t.Clone());
            if (tg.Count == 0) { eng.Note("과녁이 없어요. ◉로 과녁을 먼저 놓으세요."); return; }
            var s = eng.S;
            stopEv = new ManualResetEvent(false);
            On = true; Loops = 0; Cur = -1; Started = DateTime.Now; Paused = false; pausedMs = 0; Total = tg.Count;
            var h = RunChanged; if (h != null) h(true);
            Point home = Native.Cursor();
            string setName = eng.St.CurName ?? "";
            th = new Thread(() =>
            {
                int res = 0; string detail = "";
                try
                {
                    if (s.TStartDelay > 0 && stopEv.WaitOne(s.TStartDelay)) return;
                    while (!stopEv.WaitOne(0))
                    {
                        for (int i = 0; i < tg.Count && !stopEv.WaitOne(0); i++)
                        {
                            if (!WaitPause()) break;
                            Cur = i;
                            var t = tg[i];
                            for (int c = 0; c < Math.Max(1, t.Count) && !stopEv.WaitOne(0); c++)
                            {
                                Do(t, s);
                                if (c < t.Count - 1 && stopEv.WaitOne(Math.Max(20, s.TInterval / 2))) break;
                            }
                            int w = (t.Wait > 0 ? t.Wait : s.TInterval) + (s.TRand > 0 ? rnd.Next(s.TRand + 1) : 0);
                            if (stopEv.WaitOne(Math.Max(1, w))) break;
                        }
                        Loops++;
                        if (s.TStopMode == 1 && Loops >= Math.Max(1, s.TRepeat)) break;
                        if (s.TStopMode == 2 && Elapsed.TotalSeconds >= s.TSec) break;
                        if (s.TLoopDelay > 0 && stopEv.WaitOne(s.TLoopDelay)) break;
                    }
                }
                catch (Exception ex) { res = 3; detail = "오류: " + ex.Message; Log.Write("과녁 실행", ex); }
                finally
                {
                    if (res == 0 && stopEv.WaitOne(0)) res = 1;
                    try
                    {
                        if (s.LogRuns)
                            RunLog.Add(new RunRec
                            {
                                At = Started.ToString("yyyy-MM-dd HH:mm:ss"), Name = "과녁" + (setName.Length > 0 ? ": " + setName : "") + " (" + tg.Count + "개)",
                                Kind = 1, Sec = Elapsed.TotalSeconds, Passes = Loops, Res = res, Detail = detail
                            });
                    }
                    catch { }
                    try
                    {
                        bool done = (s.TStopMode == 1 && Loops >= Math.Max(1, s.TRepeat)) || (s.TStopMode == 2 && Elapsed.TotalSeconds >= s.TSec);
                        int k = res == 3 ? 3 : res == 0 && done ? 0 : 1;
                        eng.EndAlert("과녁 실행", k, detail, Elapsed.TotalSeconds, Loops);
                    }
                    catch { }
                    try { Input.Button(0, false); } catch { }
                    if (s.TReturnMouse) Input.MoveTo(home.X, home.Y);
                    On = false; Cur = -1;
                    var hh = RunChanged; if (hh != null) hh(false);
                    eng.Changed();
                }
            }) { IsBackground = true };
            th.Start();
            eng.Changed();
        }

        int J(int v, Settings s) { return s.TJitter > 0 ? v + rnd.Next(-s.TJitter, s.TJitter + 1) : v; }

        void Do(Tgt t, Settings s)
        {
            int x = J(t.X, s), y = J(t.Y, s);
            if (t.Kind == 1)
            {
                int x2 = J(t.X2, s), y2 = J(t.Y2, s);
                Input.MoveTo(x, y); Thread.Sleep(25);
                Input.Button(t.Btn, true);
                int ms = Math.Max(30, t.Ms), steps = Math.Max(8, ms / 10);
                var sw = System.Diagnostics.Stopwatch.StartNew();
                for (int k = 1; k <= steps; k++)
                {
                    if (stopEv.WaitOne(0)) break;
                    double f = (double)k / steps;
                    f = f * f * (3 - 2 * f);   // 부드럽게 출발·도착
                    Input.MoveTo((int)Math.Round(x + (x2 - x) * f), (int)Math.Round(y + (y2 - y) * f));
                    int due = ms * k / steps - (int)sw.ElapsedMilliseconds;
                    if (due > 0) Thread.Sleep(due);
                }
                Input.MoveTo(x2, y2); Thread.Sleep(15);
                Input.Button(t.Btn, false);
                return;
            }
            Input.MoveTo(x, y); Thread.Sleep(25);   // 프로그램이 새 위치를 알아차릴 틈
            if (t.Mode == 2)
            {
                Input.Button(t.Btn, true);
                stopEv.WaitOne(t.Hold > 0 ? t.Hold : 600);
                Input.Button(t.Btn, false);
                return;
            }
            Input.Button(t.Btn, true); Thread.Sleep(12); Input.Button(t.Btn, false);
            if (t.Mode == 1) { Thread.Sleep(60); Input.Button(t.Btn, true); Thread.Sleep(12); Input.Button(t.Btn, false); }
        }

        public void Stop() { if (stopEv != null) stopEv.Set(); }

        // 일시정지: 지금 과녁까지 하고 멈춤, 다시 누르면 이어서
        public void TogglePause()
        {
            if (!On) return;
            if (Paused) { pausedMs += (DateTime.Now - pauseAt).TotalMilliseconds; Paused = false; }
            else { pauseAt = DateTime.Now; Paused = true; }
            eng.Changed();
        }
        bool WaitPause()
        {
            while (Paused) if (stopEv.WaitOne(50)) return false;
            return !stopEv.WaitOne(0);
        }
        public TimeSpan Elapsed
        {
            get
            {
                double ms = ((Paused ? pauseAt : DateTime.Now) - Started).TotalMilliseconds - pausedMs;
                return TimeSpan.FromMilliseconds(Math.Max(0, ms));
            }
        }

        public string Status()
        {
            var s = eng.S;
            string left = s.TStopMode == 1 ? " / " + s.TRepeat : "";
            string tm = s.TStopMode == 2 ? "  " + Math.Max(0, s.TSec - (int)Elapsed.TotalSeconds) + "초 남음" : "";
            return (Paused ? "❚❚ 일시정지  " : "▶ 과녁 실행 중  ") + (Loops + 1) + left + "바퀴" + tm;
        }
    }
}
