using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Threading;
using System.Windows.Forms;

namespace KeyMacroPro
{
    static class TestMain
    {
        static int fails = 0;
        static void Check(bool ok, string name) { Console.WriteLine((ok ? "  OK   " : "  FAIL ") + name); if (!ok) fails++; }

        [STAThread]
        static void Main()
        {
            Application.EnableVisualStyles();
            var st = new Store();
            var eng = new Engine(st);

            // 1. 반복: 3번 × 30ms
            var m = new Macro { Name = "loop", Repeat = 1 };
            m.Acts.Add(new Act { Type = T.LoopStart, Count = 3 });
            m.Acts.Add(new Act { Type = T.Delay, Ms = 30 });
            m.Acts.Add(new Act { Type = T.LoopEnd });
            st.Macros.Add(m);
            var sw = Stopwatch.StartNew(); eng.Start(m); Wait(eng, m); sw.Stop();
            Check(sw.ElapsedMilliseconds >= 85 && sw.ElapsedMilliseconds < 200, "반복 3번 (" + sw.ElapsedMilliseconds + "ms, 약 90 기대)");

            // 2. 겹친 반복 2×3 = 6번
            var m2 = new Macro { Name = "nest" };
            m2.Acts.Add(new Act { Type = T.LoopStart, Count = 2 });
            m2.Acts.Add(new Act { Type = T.LoopStart, Count = 3 });
            m2.Acts.Add(new Act { Type = T.Delay, Ms = 20 });
            m2.Acts.Add(new Act { Type = T.LoopEnd });
            m2.Acts.Add(new Act { Type = T.LoopEnd });
            st.Macros.Add(m2);
            sw.Restart(); eng.Start(m2); Wait(eng, m2); sw.Stop();
            Check(sw.ElapsedMilliseconds >= 115 && sw.ElapsedMilliseconds < 250, "겹친 반복 6번 (" + sw.ElapsedMilliseconds + "ms, 약 120 기대)");

            // 3. 라벨 건너뛰기: goto 로 긴 대기 건너뜀
            var m3 = new Macro { Name = "goto" };
            m3.Acts.Add(new Act { Type = T.Goto, Label = "끝" });
            m3.Acts.Add(new Act { Type = T.Delay, Ms = 2000 });
            m3.Acts.Add(new Act { Type = T.Label, Label = "끝" });
            m3.Acts.Add(new Act { Type = T.Delay, Ms = 10 });
            st.Macros.Add(m3);
            sw.Restart(); eng.Start(m3); Wait(eng, m3); sw.Stop();
            Check(sw.ElapsedMilliseconds < 300, "라벨로 이동 (" + sw.ElapsedMilliseconds + "ms)");

            // 4. 무한 반복 + 정지
            var m4 = new Macro { Name = "inf", Repeat = 0 };
            m4.Acts.Add(new Act { Type = T.Delay, Ms = 1000 });
            st.Macros.Add(m4);
            eng.Start(m4); Thread.Sleep(100);
            Check(eng.IsRunning(m4), "무한 반복 실행 중");
            sw.Restart(); eng.StopAll(); Wait(eng, m4); sw.Stop();
            Check(!eng.IsRunning(m4) && sw.ElapsedMilliseconds < 200, "전체 정지 즉시 멈춤 (" + sw.ElapsedMilliseconds + "ms)");

            // 5. 속도 200% → 대기 절반
            var m5 = new Macro { Name = "speed", Speed = 200 };
            m5.Acts.Add(new Act { Type = T.Delay, Ms = 200 });
            st.Macros.Add(m5);
            sw.Restart(); eng.Start(m5); Wait(eng, m5); sw.Stop();
            Check(sw.ElapsedMilliseconds >= 95 && sw.ElapsedMilliseconds < 180, "속도 200% (" + sw.ElapsedMilliseconds + "ms, 약 100 기대)");

            // 6. 다른 매크로 실행 (Call)
            var m6 = new Macro { Name = "caller" };
            m6.Acts.Add(new Act { Type = T.Call, Text = "speed" });
            m6.Acts.Add(new Act { Type = T.Delay, Ms = 10 });
            st.Macros.Add(m6);
            sw.Restart(); eng.Start(m6); Wait(eng, m6); sw.Stop();
            Check(sw.ElapsedMilliseconds >= 100, "다른 매크로 실행 (" + sw.ElapsedMilliseconds + "ms)");

            // 7. 정지 줄
            var m7 = new Macro { Name = "stop", Repeat = 0 };
            m7.Acts.Add(new Act { Type = T.Stop });
            m7.Acts.Add(new Act { Type = T.Delay, Ms = 3000 });
            st.Macros.Add(m7);
            sw.Restart(); eng.Start(m7); Wait(eng, m7); sw.Stop();
            Check(sw.ElapsedMilliseconds < 200, "매크로 정지 줄 (" + sw.ElapsedMilliseconds + "ms)");

            // 8. 건너뛰기 줄
            var m8 = new Macro { Name = "off" };
            m8.Acts.Add(new Act { Type = T.Delay, Ms = 3000, Off = true });
            st.Macros.Add(m8);
            sw.Restart(); eng.Start(m8); Wait(eng, m8); sw.Stop();
            Check(sw.ElapsedMilliseconds < 200, "건너뛰기 줄 (" + sw.ElapsedMilliseconds + "ms)");

            // 9. 녹화 정리: 키 누르고 떼기 → 한 줄, 클릭 → 한 줄, 고아 떼기 무시
            var rec = eng.Rec;
            rec.Start(m);
            rec.Mouse(Native.WM_LBUTTONUP, 10, 10, 0, 900);       // 녹화 버튼 떼기 (무시돼야)
            rec.Key(65, true, 1000); rec.Key(65, true, 1030); rec.Key(65, false, 1060);
            rec.Mouse(Native.WM_LBUTTONDOWN, 100, 200, 0, 1500); rec.Mouse(Native.WM_LBUTTONUP, 101, 200, 0, 1580);
            rec.Key(87, true, 2000); rec.Key(87, false, 4000);    // 2초 꾹
            var acts = rec.Finish();
            var sb = new List<string>(); foreach (var a in acts) sb.Add(T.Name(a.Type) + "[" + Desc.Of(a) + "]");
            Console.WriteLine("       녹화 결과: " + string.Join(" / ", sb));
            Check(acts.Count == 7 && acts[0].Type == T.Key && acts[0].Mode == 0 && acts[2].Type == T.Click && acts[2].Mode == 0
                  && acts[4].Mode == 1 && acts[5].Ms == 2000 && acts[6].Mode == 2, "녹화 정리");

            // 10. 이미지 찾기 (가상 화면)
            var f = new Form { FormBorderStyle = FormBorderStyle.None, StartPosition = FormStartPosition.Manual, Location = new Point(300, 200), Size = new Size(400, 300), TopMost = true };
            var noise = new Bitmap(400, 300);
            var rnd = new Random(7);
            for (int y = 0; y < 300; y++) for (int x = 0; x < 400; x++) noise.SetPixel(x, y, Color.FromArgb(rnd.Next(256), rnd.Next(256), rnd.Next(256)));
            f.BackgroundImage = noise;
            f.Show(); Application.DoEvents(); Thread.Sleep(800); Application.DoEvents();
            var shot = Finder.Capture(new Rectangle(300 + 150, 200 + 100, 40, 30));
            string tp = System.IO.Path.Combine(System.IO.Path.GetTempPath(), "tpl_test.png");
            shot.Save(tp, System.Drawing.Imaging.ImageFormat.Png);
            Point p;
            sw.Restart();
            bool found = Finder.FindImage(tp, Finder.Screen(), 95, 10, out p);
            sw.Stop();
            Check(found && p.X == 300 + 150 + 20 && p.Y == 200 + 100 + 15, "이미지 찾기 전체 화면 (" + p + ", " + sw.ElapsedMilliseconds + "ms)");
            bool nf = Finder.FindImage(tp, new Rectangle(0, 0, 250, 150), 95, 10, out p);
            Check(!nf, "다른 영역에서는 못 찾음");
            // 10-1. 시험용 가장 비슷한 곳
            using (var full = Finder.Capture(new Rectangle(300, 200, 400, 300)))
            {
                sw.Restart();
                var bst = Finder.Best(full, new Point(300, 200), tp, 10);
                sw.Stop();
                Check(bst != null && bst.Pct == 100 && bst.At == new Point(470, 315) && bst.Other < 60, "가장 비슷한 곳 100% (" + (bst == null ? "없음" : bst.At + " 다른 곳 " + bst.Other + "%") + ", " + sw.ElapsedMilliseconds + "ms)");
                // 그림 자리 15% 망가뜨리기
                var bad = (Bitmap)full.Clone(); var r2 = new Random(1);
                for (int y = 0; y < 30; y++) for (int x = 0; x < 40; x++) if (r2.Next(100) < 15) { var o = bad.GetPixel(150 + x, 100 + y); bad.SetPixel(150 + x, 100 + y, Color.FromArgb(255 - o.R, 255 - o.G, 255 - o.B)); }
                var bb2 = Finder.Best(bad, new Point(300, 200), tp, 10);
                Point q;
                Check(bb2 != null && bb2.Pct >= 80 && bb2.Pct <= 90 && bb2.At == new Point(470, 315), "망가진 그림 점수 " + (bb2 == null ? "없음" : bb2.Pct + "%"));
                Check(!Finder.FindImageIn(bad, new Point(300, 200), tp, 95, 10, out q) && Finder.FindImageIn(bad, new Point(300, 200), tp, bb2.Pct - 3, 10, out q) && q == new Point(470, 315), "알려준 %로 낮추면 찾음");
                bad.Dispose();
            }
            // 10-2. 그림 여러 장: 없는 그림 + 있는 그림
            string tpOther = System.IO.Path.Combine(System.IO.Path.GetTempPath(), "tpl_other.png");
            using (var ob = new Bitmap(40, 30)) { var ro = new Random(99); for (int y = 0; y < 30; y++) for (int x = 0; x < 40; x++) ob.SetPixel(x, y, Color.FromArgb(ro.Next(256), ro.Next(256), ro.Next(256))); ob.Save(tpOther, System.Drawing.Imaging.ImageFormat.Png); }
            var am = new Act { Type = T.Image, Path = "/x/a.png", More = "/x/b.png\n\n/x/a.png" };
            Check(am.Imgs().Count == 2, "그림 목록 정리 " + am.Imgs().Count);
            var mm = new Macro { Name = "multi" };
            var ai = new Act { Type = T.Image, Thr = 95, Tol = 10, ClickFound = false, OkDo = 1, OkLabel = "있음" };
            ai.SetImgs(new List<string> { tpOther, tp });
            mm.Acts.Add(ai); mm.Acts.Add(new Act { Type = T.Delay, Ms = 2000 }); mm.Acts.Add(new Act { Type = T.Label, Label = "있음" });
            var backM = Store.MacrosFromJson(Store.ToJson(new Store { Settings = null, Macros = new List<Macro> { mm } }));
            Check(backM.Count == 1 && backM[0].Acts[0].Imgs().Count == 2, "여러 그림 저장·불러오기");

            // 색 찾기
            var c = noise.GetPixel(77, 55);
            bool cf = Finder.FindColor(new Rectangle(300 + 77, 200 + 55, 5, 5), c.ToArgb() & 0xFFFFFF, 0, out p);
            Check(cf && p.X == 377 && p.Y == 255, "영역에서 색 찾기 (" + p + ")");

            // 11. 이미지 조건 → 라벨 분기
            var m9 = new Macro { Name = "imgbranch" };
            m9.Acts.Add(new Act { Type = T.Image, Path = tp, Thr = 95, Tol = 10, OkDo = 1, OkLabel = "있음" });
            m9.Acts.Add(new Act { Type = T.Delay, Ms = 2000 });
            m9.Acts.Add(new Act { Type = T.Label, Label = "있음" });
            st.Macros.Add(m9);
            sw.Restart(); eng.Start(m9); Wait(eng, m9); sw.Stop();
            Check(sw.ElapsedMilliseconds < 1000, "이미지 있으면 라벨로 (" + sw.ElapsedMilliseconds + "ms)");
            st.Macros.Add(mm);
            sw.Restart(); eng.Start(mm); Wait(eng, mm); sw.Stop();
            Check(sw.ElapsedMilliseconds < 1000, "그림 여러 장 중 하나라도 있으면 라벨로 (" + sw.ElapsedMilliseconds + "ms)");
            // 멈추면 알림
            string alertT = null; eng.OnAlert += (t, d) => alertT = t + " / " + d;
            st.Settings.NotifyEnd = 1;
            var m10 = new Macro { Name = "imgfail" };
            m10.Acts.Add(new Act { Type = T.Image, Path = tp, Thr = 95, Tol = 10, RX1 = 0, RY1 = 0, RX2 = 250, RY2 = 150, Timeout = 300, FailDo = 2 });
            m10.Acts.Add(new Act { Type = T.Delay, Ms = 2000 });
            st.Macros.Add(m10);
            sw.Restart(); eng.Start(m10); Wait(eng, m10); sw.Stop();
            Check(sw.ElapsedMilliseconds >= 280 && sw.ElapsedMilliseconds < 1200, "못 찾으면 300ms 기다리고 정지 (" + sw.ElapsedMilliseconds + "ms)");
            Thread.Sleep(50);
            Check(alertT != null && alertT.Contains("imgfail") && alertT.Contains("조건 때문에"), "조건으로 멈추면 알림 (" + alertT + ")");
            alertT = null; eng.Start(mm); Wait(eng, mm); Thread.Sleep(50);
            Check(alertT == null, "끝까지 돌면 알림 안 함 (설정 1)");
            st.Settings.NotifyEnd = 2; eng.Start(mm); Wait(eng, mm); Thread.Sleep(50);
            Check(alertT != null && alertT.Contains("끝까지"), "끝날 때도 알림 (설정 2)");
            st.Settings.NotifyEnd = 0; alertT = null; eng.Start(m10); Wait(eng, m10); Thread.Sleep(50);
            Check(alertT == null, "알림 끔");
            st.Settings.NotifyEnd = 1;
            // 11-2. 횟수 조건: 3번째 찾으면 정지 / 2번 연속 못 찾으면 정지 + 실행 기록
            st.Settings.LogRuns = true;
            var m11 = new Macro { Name = "cnt-ok" };
            m11.Acts.Add(new Act { Type = T.LoopStart, Count = 0 });
            m11.Acts.Add(new Act { Type = T.Image, Path = tp, Thr = 95, Tol = 10, RX1 = 400, RY1 = 250, RX2 = 560, RY2 = 400, OkDo = 2, OkN = 3 });
            m11.Acts.Add(new Act { Type = T.LoopEnd });
            st.Macros.Add(m11);
            eng.Start(m11); Wait(eng, m11);
            var last = RunLog.All(); var lr = last[last.Count - 1];
            Check(!eng.IsRunning(m11) && lr.Name == "cnt-ok" && lr.Finds == 3 && lr.Res == 2, "3번째 찾으면 정지 (찾음 " + lr.Finds + ", 결과 " + lr.Res + ")");
            var m12 = new Macro { Name = "cnt-fail" };
            m12.Acts.Add(new Act { Type = T.LoopStart, Count = 0 });
            m12.Acts.Add(new Act { Type = T.Image, Path = tp, Thr = 95, Tol = 10, RX1 = 0, RY1 = 0, RX2 = 250, RY2 = 150, FailDo = 2, FailN = 2 });
            m12.Acts.Add(new Act { Type = T.LoopEnd });
            st.Macros.Add(m12);
            eng.Start(m12); Wait(eng, m12);
            last = RunLog.All(); lr = last[last.Count - 1];
            Check(!eng.IsRunning(m12) && lr.Name == "cnt-fail" && lr.Misses == 2 && lr.Res == 2 && lr.Shot.Length > 0 && System.IO.File.Exists(RunLog.ShotPath(lr)), "2번 연속 못 찾으면 정지 + 사진 (" + lr.Misses + ", " + lr.Shot + ")");
            Check(lr.Detail.Contains("2번 연속"), "기록 설명: " + lr.Detail);
            f.Close();

            // 11-3. 글자 맞추기 (띄어쓰기 무시, 여러 단어 영역 합치기)
            var ws = new List<Ocr.Word> {
                new Ocr.Word { Line = 0, R = new Rectangle(10, 10, 30, 20), Text = "보상" },
                new Ocr.Word { Line = 0, R = new Rectangle(50, 10, 30, 20), Text = "받기" },
                new Ocr.Word { Line = 1, R = new Rectangle(10, 50, 40, 20), Text = "Start" } };
            Rectangle hr;
            bool g1 = Ocr.Match(ws, "보상 받기", 0, out hr);
            bool g2 = Ocr.Match(ws, "start", 1, out hr) && hr.Y == 50;
            bool g3 = !Ocr.Match(ws, "보상", 1, out hr) && Ocr.Match(ws, "상받", 0, out hr);
            Rectangle hr1; Ocr.Match(ws, "보상받기", 0, out hr1);
            Check(g1 && g2 && g3 && hr1.X == 10 && hr1.Right == 80, "글자 맞추기 (" + hr1 + ")");

            // 12. 저장/불러오기
            st.Save("/tmp/km_test.json");
            var back = Store.Load("/tmp/km_test.json");
            Check(back.Macros.Count == st.Macros.Count && back.Macros[0].Acts.Count == 3 && back.Macros[0].Acts[0].Type == T.LoopStart, "저장 후 불러오기");

            // 13. 모든 동작 설정 창 열기
            Th.SetTheme(2);
            int okDlg = 0, total = 0;
            foreach (var g in T.Groups)
                for (int i = 1; i < g.Length; i++)
                {
                    total++;
                    try
                    {
                        var d = new ActDialog(new Act { Type = g[i] }, new List<string> { "처음" }, new List<string> { "loop" });
                        d.Show(); Application.DoEvents();
                        d.Close(); d.Dispose(); okDlg++;
                    }
                    catch (Exception ex) { Console.WriteLine("       " + g[i] + ": " + ex.Message); }
                }
            Check(okDlg == total, "동작 설정 창 " + okDlg + "/" + total + "개 열림");

            // 14. 녹화 → 과녁 바꾸기
            var ps = new List<Tgts.Press> {
                new Tgts.Press { Btn = 0, X = 100, Y = 100, X2 = 101, Y2 = 100, Down = 0, Up = 40 },        // 클릭
                new Tgts.Press { Btn = 0, X = 300, Y = 300, X2 = 300, Y2 = 300, Down = 1040, Up = 1080 },   // 더블 1
                new Tgts.Press { Btn = 0, X = 302, Y = 301, X2 = 302, Y2 = 301, Down = 1200, Up = 1240 },   // 더블 2
                new Tgts.Press { Btn = 1, X = 500, Y = 200, X2 = 500, Y2 = 200, Down = 2000, Up = 2900 },   // 오른쪽 길게
                new Tgts.Press { Btn = 0, X = 100, Y = 600, X2 = 400, Y2 = 600, Down = 3400, Up = 3700 } }; // 드래그
            var tl = Tgts.FromPresses(ps);
            Check(tl.Count == 4 && tl[0].Kind == 0 && tl[0].Wait == 1000 && tl[1].Mode == 1 && tl[2].Btn == 1 && tl[2].Mode == 2 && tl[2].Hold == 900
                  && tl[3].Kind == 1 && tl[3].X2 == 400 && tl[3].Ms == 300 && tl[2].Wait == 500, "녹화 → 과녁 (클릭·더블·길게·드래그·대기)");

            // 15. 버전 비교
            Check(Updater.Compare("2.0.1", "2.0.0") > 0 && Updater.Compare("v2.10", "2.9") > 0 && Updater.Compare("2.0", "2.0.0") == 0 && Updater.Compare("1.9.9", "2.0") < 0, "버전 비교");

            // 16. 과녁 실행 (횟수 2바퀴)
            st.Settings.TStopMode = 1; st.Settings.TRepeat = 2; st.Settings.TInterval = 30;
            var run = new List<Tgt> { new Tgt { X = 10, Y = 10 }, new Tgt { X = 20, Y = 20, Wait = 50 }, new Tgt { X = 5, Y = 5, Off = true } };
            sw.Restart(); eng.Targets.Start(run);
            for (int i = 0; i < 300 && eng.Targets.On; i++) { Thread.Sleep(5); Application.DoEvents(); }
            sw.Stop();
            Check(!eng.Targets.On && eng.Targets.Loops == 2 && sw.ElapsedMilliseconds >= 150 && sw.ElapsedMilliseconds < 900, "과녁 2바퀴 (" + sw.ElapsedMilliseconds + "ms, 약 160 기대)");

            // 17. 과녁 저장·불러오기
            st.Cur = new List<Tgt> { new Tgt { X = 1, Y = 2, Kind = 1, X2 = 3, Y2 = 4 } };
            st.Sets.Add(new TSet { Name = "테스트", Tgts = Tgts.Copy(st.Cur) });
            st.Save("/tmp/km_test2.json");
            var b2 = Store.Load("/tmp/km_test2.json");
            Check(b2.Cur.Count == 1 && b2.Cur[0].X2 == 3 && b2.Sets.Count == 1 && b2.Sets[0].Tgts[0].Kind == 1, "과녁 저장 후 불러오기");

            // 18. 아이콘 리소스
            int icoOk = 0;
            foreach (var n in new[] { "play", "stop", "target", "swipe", "minus", "rec", "save", "list", "gear", "eye", "eyeoff", "down", "left", "close", "check", "undo", "pause" })
            { var b = Ico.Get(n, Color.White, 32); if (b.GetPixel(16, 16).A > 0 || b.GetPixel(12, 16).A > 0 || b.GetPixel(16, 12).A > 0 || b.GetPixel(20, 16).A > 0 || b.GetPixel(16, 20).A > 0) icoOk++; else Console.WriteLine("       빈 아이콘: " + n); }
            Check(icoOk >= 15, "아이콘 " + icoOk + "/17개");

            // 19. 도구 막대: 접기 단계와 화면 안 유지
            var bar = new BarForm { S = st.Settings, Running = () => false, TargetsHidden = () => false };
            st.Settings.BarLayout = 0;
            bar.Show(); bar.Location = new Point(Screen.PrimaryScreen.WorkingArea.Right - 30, Screen.PrimaryScreen.WorkingArea.Bottom - 20);
            bar.Level = 0; bar.Relayout(); Application.DoEvents();
            var wa = Screen.PrimaryScreen.WorkingArea;
            bool inside0 = wa.Contains(bar.Bounds); int h0 = bar.Height;
            bar.Level = 1; bar.Relayout(); int h1 = bar.Height; bool inside1 = wa.Contains(bar.Bounds);
            bar.Level = 2; bar.Relayout(); int h2 = bar.Height; bool anchored = bar.Bottom == wa.Bottom;
            Check(inside0 && inside1 && h0 > h1 && h1 > h2 && anchored, "막대 3단계 접기 + 화면 안 (" + h0 + "/" + h1 + "/" + h2 + ")");
            bar.Close();

            // 20. 과녁 설정창·메인 창 열기
            try { var td = new TgtDialog(new Tgt { Kind = 1, X2 = 50 }, 0, st.Settings); td.Show(); Application.DoEvents(); td.Close(); Check(true, "과녁 설정창 열림"); }
            catch (Exception ex) { Check(false, "과녁 설정창: " + ex.Message); }

            // 21. 기록 탭
            try
            {
                var lf = new Form { Size = new Size(1000, 600) }; var lp = new LogPage(null, st); var pg = new Panel { Dock = DockStyle.Fill }; lf.Controls.Add(pg);
                lp.Build(pg); lf.Show(); lp.Show(); Application.DoEvents(); lf.Close(); Check(true, "기록 탭 만들기");
            }
            catch (Exception ex) { Check(false, "기록 탭: " + ex); }

            Console.WriteLine(fails == 0 ? "\n전부 통과" : "\n실패 " + fails + "개");
            Environment.Exit(fails);
        }

        static void Wait(Engine e, Macro m)
        {
            Thread.Sleep(20);
            for (int i = 0; i < 500 && e.IsRunning(m); i++) { Thread.Sleep(5); Application.DoEvents(); }
        }
    }
}
