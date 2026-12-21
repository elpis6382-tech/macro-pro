using System;
using System.Collections.Generic;
using System.Drawing;
using System.IO;
using System.Windows.Forms;

namespace KeyMacroPro
{
    static class Desc
    {
        static string Pos(int x, int y) { return x < 0 || y < 0 ? "현재 위치" : "(" + x + ", " + y + ")"; }
        static string Hex(int rgb) { return "#" + (rgb & 0xFFFFFF).ToString("X6"); }
        static string KeyMode(int m) { return m == 1 ? " 누르기" : m == 2 ? " 떼기" : ""; }
        static string Branch(Act a)
        {
            string okn = a.OkN > 1 ? " (" + a.OkN + "번째)" : "", non = a.FailN > 1 ? " (" + a.FailN + "번 연속)" : "";
            string ok = a.OkDo == 1 ? "있으면" + okn + " → [" + a.OkLabel + "]" : a.OkDo == 2 ? "있으면" + okn + " → 정지" : "";
            string no = a.FailDo == 1 ? "없으면" + non + " → [" + a.FailLabel + "]" : a.FailDo == 2 ? "없으면" + non + " → 정지" : "";
            string s = (ok + (ok != "" && no != "" ? ", " : "") + no);
            return s == "" ? "" : "  · " + s;
        }
        static string Wait(Act a) { return a.Timeout > 0 ? "  · 최대 " + (a.Timeout / 1000.0).ToString("0.#") + "초 기다림" : ""; }

        public static string Of(Act a)
        {
            switch (a.Type)
            {
                case T.Key:
                    return KeyName.Of(a.Vk, a.Ctrl, a.Shift, a.Alt, a.Win) + KeyMode(a.Mode) + (a.Count > 1 ? " × " + a.Count : "") +
                           (a.Mode == 0 && a.Ms > 30 ? "  (" + a.Ms + "ms 누름)" : "");
                case T.Text: return (a.Mode == 1 ? "[붙여넣기] " : "") + "\"" + (a.Text ?? "").Replace("\r", "").Replace("\n", "⏎") + "\"";
                case T.BgKey: return "[" + a.Win2 + "] 창에 " + KeyName.Base(a.Vk) + KeyMode(a.Mode) + (a.Count > 1 ? " × " + a.Count : "");
                case T.Click:
                    {
                        string m = a.Mode == 1 ? "누르기" : a.Mode == 2 ? "떼기" : a.Mode == 3 ? "더블클릭" : "클릭";
                        return KeyName.Btn(a.Btn) + " " + m + " · " + Pos(a.X, a.Y) + (a.Count > 1 ? " × " + a.Count : "");
                    }
                case T.Move: return Pos(a.X, a.Y) + "로 이동" + (a.Ms > 15 ? " (" + a.Ms + "ms 동안)" : "");
                case T.Drag: return KeyName.Btn(a.Btn) + " 버튼으로 " + Pos(a.X, a.Y) + " → " + Pos(a.X2, a.Y2);
                case T.Wheel: return (a.Count >= 0 ? "위로 " : "아래로 ") + Math.Abs(a.Count) + "칸" + (a.X >= 0 ? " · " + Pos(a.X, a.Y) : "");
                case T.BgClick: return "[" + a.Win2 + "] 창 안 (" + a.X + ", " + a.Y + ") " + KeyName.Btn(a.Btn) + " 클릭";
                case T.Delay: return a.Ms + "ms" + (a.RandMs > 0 ? " + 랜덤 0~" + a.RandMs + "ms" : "") + "  (" + (a.Ms / 1000.0).ToString("0.###") + "초)";
                case T.Color:
                    return Hex(a.Rgb) + " 색 " + (a.RX1 >= 0 && a.RX2 > a.RX1 ? "영역에서 찾기" : Pos(a.X, a.Y) + "에서 확인") +
                           (a.ClickFound ? " · 찾으면 클릭" : "") + Wait(a) + Branch(a);
                case T.Image:
                    return Path.GetFileName(a.Path ?? "") + " · " + a.Thr + "% " + (a.RX1 >= 0 && a.RX2 > a.RX1 ? "(영역)" : "(전체 화면)") +
                           (a.ClickFound ? " · 찾으면 클릭" : "") + Wait(a) + Branch(a);
                case T.Ocr:
                    return "\"" + (a.Text ?? "") + "\" 글자" + (a.Match == 1 ? " (줄 전체가 똑같이)" : "") + " · " + (a.RX1 >= 0 && a.RX2 > a.RX1 ? "(영역)" : "(전체 화면)") +
                           (a.ClickFound ? " · 찾으면 클릭" : "") + Wait(a) + Branch(a);
                case T.Window: return "\"" + a.Win2 + "\" 창 " + (a.Mode == 0 ? "찾아서 앞으로" : "있는지 확인") + Wait(a) + Branch(a);
                case T.LoopStart: return a.Count <= 0 ? "무한 반복 ↓" : a.Count + "번 반복 ↓";
                case T.LoopEnd: return "↑ 반복 시작으로";
                case T.Label: return "【" + a.Label + "】";
                case T.Goto: return "【" + a.Label + "】로 가기";
                case T.Call: return "\"" + a.Text + "\" 실행 후 이어서";
                case T.Stop: return "여기서 매크로 끝";
                case T.Run: return a.Path + (string.IsNullOrEmpty(a.Text) ? "" : " " + a.Text);
                case T.Sound: return (a.Mode == 0 ? "삐 " + a.Count + "Hz" : "알림음") + (string.IsNullOrEmpty(a.Text) ? "" : " · \"" + a.Text + "\"");
                case T.Comment: return "💬 " + a.Text;
            }
            return "";
        }
    }

    class ActDialog : Form
    {
        public Act A;
        readonly ComboBox typeBox;
        readonly Panel body;
        readonly List<string> labels, macros;
        readonly List<Action> commit = new List<Action>();
        readonly List<Func<string>> checks = new List<Func<string>>();
        static readonly List<string> typeOrder = new List<string>();

        static ActDialog()
        {
            foreach (var g in T.Groups) for (int i = 1; i < g.Length; i++) typeOrder.Add(g[i]);
        }

        public ActDialog(Act src, List<string> labels, List<string> macros)
        {
            A = src.Clone();
            this.labels = labels; this.macros = macros;
            Text = "동작 설정";
            BackColor = Th.Bg; ForeColor = Th.Text; Font = Th.F;
            StartPosition = FormStartPosition.CenterParent;
            Size = new Size(Th.P(640), Th.P(620));
            MinimumSize = new Size(Th.P(520), Th.P(400));
            ShowInTaskbar = false;
            MaximizeBox = false; MinimizeBox = false;
            KeyPreview = true;

            var top = new Panel { Dock = DockStyle.Top, Height = Th.P(56), BackColor = Th.Panel, Padding = new Padding(Th.P(14), Th.P(12), Th.P(14), 0) };
            var tl = Th.L("동작 종류", Th.FB); tl.Margin = new Padding(0, Th.P(7), Th.P(10), 0);
            var names = new List<string>();
            foreach (var t in typeOrder) names.Add(T.Name(t));
            typeBox = Th.Combo(names.ToArray(), Math.Max(0, typeOrder.IndexOf(A.Type)), 230);
            typeBox.MaxDropDownItems = 24;
            var tf = new Flow().Add(tl, typeBox);
            tf.Location = new Point(Th.P(14), Th.P(10));
            top.Controls.Add(tf);

            body = new Panel { Dock = DockStyle.Fill, AutoScroll = true, BackColor = Th.Bg, Padding = new Padding(Th.P(14), Th.P(10), Th.P(14), Th.P(10)) };

            var bottom = new Panel { Dock = DockStyle.Bottom, Height = Th.P(56), BackColor = Th.Panel, Padding = new Padding(Th.P(10)) };
            var ok = new Btn("확인", Th.Accent, 110) { Dock = DockStyle.Right };
            var cancel = new Btn("취소", Th.Line, 90) { Dock = DockStyle.Right };
            var gap = new Panel { Dock = DockStyle.Right, Width = Th.P(8) };
            ok.Click += (s, e) =>
            {
                foreach (var ck in checks) { string m = ck(); if (m != null) { MessageBox.Show(this, m, "확인해 주세요"); return; } }
                foreach (var c in commit) c(); DialogResult = DialogResult.OK; Close();
            };
            cancel.Click += (s, e) => { DialogResult = DialogResult.Cancel; Close(); };
            bottom.Controls.Add(ok); bottom.Controls.Add(gap); bottom.Controls.Add(cancel);
            AcceptButton = ok; CancelButton = cancel;

            Controls.Add(body); Controls.Add(top); Controls.Add(bottom);
            typeBox.SelectedIndexChanged += (s, e) =>
            {
                foreach (var c in commit) c();
                A.Type = typeOrder[typeBox.SelectedIndex];
                Build();
            };
            Build();
        }

        protected override void OnHandleCreated(EventArgs e) { base.OnHandleCreated(e); if (Th.Dark) Native.DarkTitleBar(Handle); }

        // ---------- 줄 만들기 도우미 ----------
        int rowY;
        void Row(string label, params Control[] cs)
        {
            var lb = Th.L(label, Th.F, Th.Sub);
            lb.AutoSize = false; lb.Width = Th.P(130); lb.Height = Th.P(30); lb.TextAlign = ContentAlignment.MiddleLeft;
            lb.Location = new Point(Th.P(14), rowY);
            var f = new Flow().Add(cs);
            f.Location = new Point(Th.P(150), rowY);
            f.MaximumSize = new Size(Th.P(440), 0);
            body.Controls.Add(lb); body.Controls.Add(f);
            var ps = f.GetPreferredSize(new Size(Th.P(440), 0));
            f.AutoSize = false; f.Size = new Size(Th.P(450), ps.Height);
            rowY += Math.Max(Th.P(34), ps.Height + Th.P(4));
        }
        void Info(string text, Color? c = null)
        {
            var l = Th.L(text, Th.FS, c ?? Th.Sub);
            l.MaximumSize = new Size(Th.P(560), 0);
            l.Location = new Point(Th.P(14), rowY + Th.P(2));
            body.Controls.Add(l);
            rowY += l.PreferredHeight + Th.P(10);
        }
        void Sep() { rowY += Th.P(8); }

        NumBox Num(int v, int min, int max, int step, Action<int> set, int w = 130)
        {
            var n = new NumBox(v, min, max, step, w);
            commit.Add(() => set(n.Value));
            return n;
        }
        TextBox Txt(string v, Action<string> set, int w = 280, bool multi = false)
        {
            var t = Th.Box(v ?? "", w);
            if (multi) { t.Multiline = true; t.Height = Th.P(80); t.ScrollBars = ScrollBars.Vertical; t.AcceptsReturn = true; }
            commit.Add(() => set(t.Text));
            return t;
        }
        ComboBox Cmb(string[] items, int sel, Action<int> set, int w = 180)
        {
            var c = Th.Combo(items, sel, w);
            commit.Add(() => set(Math.Max(0, c.SelectedIndex)));
            return c;
        }
        ComboBox Editable(IEnumerable<string> items, string v, Action<string> set, int w = 280)
        {
            var c = new ComboBox { DropDownStyle = ComboBoxStyle.DropDown, Width = Th.P(w), FlatStyle = FlatStyle.Flat, BackColor = Th.Panel2, ForeColor = Th.Text, Font = Th.F, Margin = new Padding(Th.P(2), Th.P(3), Th.P(6), Th.P(3)) };
            foreach (var i in items) c.Items.Add(i);
            c.Text = v ?? "";
            commit.Add(() => set(c.Text.Trim()));
            return c;
        }
        Switch Sw(bool v, Action<bool> set)
        {
            var s = new Switch(v);
            commit.Add(() => set(s.On));
            return s;
        }
        KeyBox Key(bool mods)
        {
            var k = new KeyBox(A.Vk, 200) { AllowMods = mods };
            k.Set(A.Vk, A.Ctrl, A.Shift, A.Alt);
            commit.Add(() => { A.Vk = k.Vk; A.Ctrl = k.Ctrl; A.Shift = k.Shift; A.Alt = k.Alt; });
            return k;
        }

        List<string> WindowTitles()
        {
            var l = new List<string>();
            try
            {
                Native.EnumWindows((h, p) =>
                {
                    if (Native.IsWindowVisible(h)) { var t = Native.WindowTitle(h); if (t.Length > 0 && !l.Contains(t) && t != "Program Manager") l.Add(t); }
                    return true;
                }, IntPtr.Zero);
            }
            catch { }
            return l;
        }

        // 좌표 입력 줄 (+ F8 따기)
        void PointRow(string label, Func<int> gx, Func<int> gy, Action<int, int> set, bool allowCurrent, Action<Point, Color> onPick = null)
        {
            var nx = new NumBox(Math.Max(0, gx()), 0, 99999, 1, 120);
            var ny = new NumBox(Math.Max(0, gy()), 0, 99999, 1, 120);
            var pick = new Btn("🎯 F8로 따기", Th.Accent);
            Switch cur = null;
            if (allowCurrent)
            {
                cur = new Switch(gx() < 0);
                Action upd = () => { nx.Enabled = ny.Enabled = pick.Enabled = !cur.On; };
                cur.Changed += (s, e) => upd(); upd();
                Row(label + " - 지금 마우스 위치", cur, Th.L("켜면 그 순간의 마우스 위치를 써요", Th.FS, Th.Sub));
            }
            pick.Click += (s, e) => MainForm.Instance.PickPoint(this, (p, c) =>
            {
                nx.Value = p.X; ny.Value = p.Y;
                if (onPick != null) onPick(p, c);
            });
            Row(label, Th.L("X", Th.FB), nx, Th.L("Y", Th.FB), ny, pick);
            var cs = cur;
            commit.Add(() => { if (cs != null && cs.On) set(-1, -1); else set(nx.Value, ny.Value); });
        }

        void RegionRow()
        {
            var lab = Th.L(RegText(), Th.F, Th.Text);
            var b = new Btn("▭ 영역 고르기", Th.Line);
            var clr = new Btn("전체 화면", Th.Line);
            b.Click += (s, e) =>
            {
                Rectangle r; Bitmap bm;
                if (CaptureForm.Pick(this, "찾을 영역을 드래그하세요", out r, out bm))
                {
                    A.RX1 = r.Left; A.RY1 = r.Top; A.RX2 = r.Right; A.RY2 = r.Bottom; if (bm != null) bm.Dispose();
                    lab.Text = RegText();
                }
            };
            clr.Click += (s, e) => { A.RX1 = A.RY1 = A.RX2 = A.RY2 = -1; lab.Text = RegText(); };
            Row("찾을 영역", lab, b, clr);
        }
        string RegText() { return A.RX1 >= 0 && A.RX2 > A.RX1 ? "(" + A.RX1 + "," + A.RY1 + ") ~ (" + A.RX2 + "," + A.RY2 + ")" : "전체 화면"; }

        void BranchRows()
        {
            string[] dos = { "다음 줄로 계속", "라벨로 이동", "매크로 정지" };
            Sep();
            var okc = Cmb(dos, A.OkDo, v => A.OkDo = v, 150);
            var okl = Editable(labels, A.OkLabel, v => A.OkLabel = v, 150);
            Row("찾았을 때", okc, okl);
            var fc = Cmb(dos, A.FailDo, v => A.FailDo = v, 150);
            var fl = Editable(labels, A.FailLabel, v => A.FailLabel = v, 150);
            Row("못 찾았을 때", fc, fl);
            EventHandler u = (s, e) =>
            {
                okl.Visible = okc.SelectedIndex == 1; fl.Visible = fc.SelectedIndex == 1;
                string first = null; foreach (var l in labels) { first = l; break; }
                if (first != null && okc.SelectedIndex == 1 && okl.Text.Trim() == "") okl.Text = first;
                if (first != null && fc.SelectedIndex == 1 && fl.Text.Trim() == "") fl.Text = first;
            };
            checks.Add(() =>
            {
                if (okc.SelectedIndex == 1 && okl.Text.Trim() == "") return "「찾았을 때 → 라벨로 이동」의 라벨을 골라 주세요.";
                if (fc.SelectedIndex == 1 && fl.Text.Trim() == "") return "「못 찾았을 때 → 라벨로 이동」의 라벨을 골라 주세요.";
                return null;
            });
            var okn = Num(Math.Max(1, A.OkN), 1, 1000000, 1, v => A.OkN = v, 120);
            var okInfo = Th.L("번째 찾을 때마다 위 동작  (1 = 찾을 때마다)", Th.FS, Th.Sub);
            Row("찾은 횟수", okn, okInfo);
            var fn = Num(Math.Max(1, A.FailN), 1, 1000000, 1, v => A.FailN = v, 120);
            var fInfo = Th.L("번 연속 못 찾으면 위 동작  (1 = 못 찾을 때마다)", Th.FS, Th.Sub);
            Row("못 찾은 횟수", fn, fInfo);
            EventHandler u2 = (s, e) => { okn.Enabled = okc.SelectedIndex != 0; fn.Enabled = fc.SelectedIndex != 0; };
            okc.SelectedIndexChanged += u; fc.SelectedIndexChanged += u; u(null, null);
            okc.SelectedIndexChanged += u2; fc.SelectedIndexChanged += u2; u2(null, null);
            Info("라벨로 이동: 같은 매크로 안의 「라벨」 줄로 건너뛰어요. 조건에 따라 다른 동작을 하게 만들 때 써요.");
            Info("횟수 예) 찾은 횟수 10 + 「매크로 정지」 → 10번째 찾으면 멈춤.  못 찾은 횟수 3 + 「라벨로 이동」 → 3번 연속 못 찾으면 그 라벨로. 횟수가 안 찼을 때는 다음 줄로 계속해요.");
        }

        void ClickFoundRows()
        {
            var sw = Sw(A.ClickFound, v => A.ClickFound = v);
            var btn = Cmb(new[] { "왼쪽", "오른쪽", "가운데" }, A.Btn, v => A.Btn = v, 90);
            var dbl = Cmb(new[] { "한 번 클릭", "더블클릭" }, A.Mode == 3 ? 1 : 0, v => A.Mode = v == 1 ? 3 : 0, 110);
            // 버튼이나 더블클릭을 고르면 「찾으면 클릭」도 같이 켜기
            btn.SelectionChangeCommitted += (s, e) => sw.On = true;
            dbl.SelectionChangeCommitted += (s, e) => sw.On = true;
            Row("찾으면 클릭", sw, btn, dbl);
            Row("클릭 위치 보정", Th.L("X", Th.FB), Num(A.OffX, -2000, 2000, 1, v => A.OffX = v, 110), Th.L("Y", Th.FB), Num(A.OffY, -2000, 2000, 1, v => A.OffY = v, 110));
        }

        void TimeoutRow()
        {
            Row("기다리는 시간", Num(A.Timeout, 0, 3600000, 500, v => A.Timeout = v, 140), Th.L("ms  (0 = 한 번만 확인)", Th.FS, Th.Sub));
        }

        // 지금 고른 영역을 읽어서 보여 주기 (이 창은 잠깐 숨김)
        void ReadNow(Btn b, TextBox outL, TextBox want)
        {
            var area = Finder.Region(A.RX1, A.RY1, A.RX2, A.RY2);
            b.Enabled = false; outL.ForeColor = Th.Sub; outL.Text = "읽는 중… (처음 한 번은 몇 초 걸려요)";
            double op = Opacity; Opacity = 0; Refresh();
            System.Threading.Thread.Sleep(150);
            Bitmap shot = null;
            try { shot = Finder.Capture(area); } catch { }
            Opacity = op;
            string target = want.Text; int match = A.Match;
            System.Threading.ThreadPool.QueueUserWorkItem(_ =>
            {
                string err = null, text = ""; bool hit = false;
                try
                {
                    if (shot != null)
                    {
                        var words = Ocr.ReadShot(shot, area.Location, out err);
                        text = Ocr.Text(words);
                        Rectangle r; hit = target.Trim().Length > 0 && Ocr.Match(words, target, match, out r);
                    }
                }
                catch (Exception ex) { err = ex.Message; }
                finally { if (shot != null) shot.Dispose(); }
                try
                {
                    BeginInvoke((Action)(() =>
                    {
                        if (IsDisposed) return;
                        b.Enabled = true;
                        if (err != null && text.Length == 0) { outL.ForeColor = Th.Bad; outL.Text = err; }
                        else
                        {
                            string t = text.Length == 0 ? "(읽은 글자가 없어요)" : text.Length > 400 ? text.Substring(0, 400) + " …" : text;
                            outL.ForeColor = Th.Text;
                            outL.Text = (target.Trim().Length > 0 ? (hit ? "✔ 「" + target + "」 찾았어요\r\n" : "✘ 「" + target + "」은 못 찾았어요\r\n") : "") + "읽은 글자:\r\n" + t;
                        }
                    }));
                }
                catch { }
            });
        }

        // ---------- 종류별 화면 ----------
        void Build()
        {
            commit.Clear(); checks.Clear();
            body.SuspendLayout();
            body.Controls.Clear();
            body.AutoScrollPosition = Point.Empty;
            rowY = Th.P(6);
            string[] keyModes = { "누르고 떼기", "누르기만 (꾹)", "떼기만" };

            switch (A.Type)
            {
                case T.Key:
                    Row("누를 키", Key(true));
                    Info("칸을 누른 뒤 원하는 키를 누르세요. Ctrl/Shift/Alt 조합도 돼요. (마우스 휠버튼·옆버튼도 가능)");
                    Row("방식", Cmb(keyModes, Math.Min(2, A.Mode), v => A.Mode = v));
                    Row("누르고 있는 시간", Num(A.Ms <= 0 ? 30 : A.Ms, 10, 600000, 10, v => A.Ms = v), Th.L("ms (누르고 떼기일 때)", Th.FS, Th.Sub));
                    Row("횟수", Num(Math.Max(1, A.Count), 1, 100000, 1, v => A.Count = v));
                    break;
                case T.Text:
                    Row("입력할 글자", Txt(A.Text, v => A.Text = v, 400, true));
                    Row("방식", Cmb(new[] { "한 글자씩 입력", "붙여넣기 (Ctrl+V)" }, Math.Min(1, A.Mode), v => A.Mode = v));
                    Info("한글도 돼요. 게임 채팅처럼 한 글자씩 입력이 안 되는 곳은 「붙여넣기」를 고르세요. 줄바꿈은 Enter로 입력돼요.");
                    break;
                case T.BgKey:
                    Row("보낼 창 제목", Editable(WindowTitles(), A.Win2, v => A.Win2 = v, 360));
                    Row("키", Key(false));
                    Row("방식", Cmb(keyModes, Math.Min(2, A.Mode), v => A.Mode = v));
                    Row("횟수", Num(Math.Max(1, A.Count), 1, 100000, 1, v => A.Count = v));
                    Info("창을 앞으로 띄우지 않고 키를 보내요. 메모장 같은 일반 프로그램은 잘 되지만, 대부분의 게임은 받지 않아요.", Th.Warn);
                    break;
                case T.Click:
                    Row("버튼", Cmb(new[] { "왼쪽", "오른쪽", "가운데" }, A.Btn, v => A.Btn = v));
                    Row("방식", Cmb(new[] { "클릭", "누르기만 (꾹)", "떼기만", "더블클릭" }, Math.Min(3, A.Mode), v => A.Mode = v));
                    PointRow("위치", () => A.X, () => A.Y, (x, y) => { A.X = x; A.Y = y; }, true);
                    Row("횟수", Num(Math.Max(1, A.Count), 1, 100000, 1, v => A.Count = v), Th.L("간격", Th.FS, Th.Sub), Num(A.Ms, 0, 60000, 10, v => A.Ms = v, 120), Th.L("ms", Th.FS, Th.Sub));
                    break;
                case T.Move:
                    PointRow("이동할 위치", () => Math.Max(0, A.X), () => Math.Max(0, A.Y), (x, y) => { A.X = x; A.Y = y; }, false);
                    Row("이동 시간", Num(A.Ms, 0, 60000, 50, v => A.Ms = v), Th.L("ms (0 = 순간이동, 늘리면 부드럽게)", Th.FS, Th.Sub));
                    break;
                case T.Drag:
                    Row("버튼", Cmb(new[] { "왼쪽", "오른쪽", "가운데" }, A.Btn, v => A.Btn = v));
                    PointRow("시작 위치", () => Math.Max(0, A.X), () => Math.Max(0, A.Y), (x, y) => { A.X = x; A.Y = y; }, false);
                    PointRow("끝 위치", () => Math.Max(0, A.X2), () => Math.Max(0, A.Y2), (x, y) => { A.X2 = x; A.Y2 = y; }, false);
                    Row("끄는 시간", Num(Math.Max(100, A.Ms), 50, 60000, 50, v => A.Ms = v), Th.L("ms", Th.FS, Th.Sub));
                    break;
                case T.Wheel:
                    Row("칸 수", Num(A.Count, -100, 100, 1, v => A.Count = v), Th.L("+ 위로, − 아래로", Th.FS, Th.Sub));
                    PointRow("위치", () => A.X, () => A.Y, (x, y) => { A.X = x; A.Y = y; }, true);
                    break;
                case T.BgClick:
                    Row("보낼 창 제목", Editable(WindowTitles(), A.Win2, v => A.Win2 = v, 360));
                    Row("버튼", Cmb(new[] { "왼쪽", "오른쪽", "가운데" }, A.Btn, v => A.Btn = v));
                    {
                        var nx = new NumBox(Math.Max(0, A.X), 0, 99999, 1, 120); var ny = new NumBox(Math.Max(0, A.Y), 0, 99999, 1, 120);
                        var pick = new Btn("🎯 F8로 따기", Th.Accent);
                        pick.Click += (s, e) => MainForm.Instance.PickPoint(this, (p, c) =>
                        {
                            var h = Native.WindowFromPoint(new Native.POINT { X = p.X, Y = p.Y });
                            var cp = new Native.POINT { X = p.X, Y = p.Y };
                            try { Native.ScreenToClient(h, ref cp); } catch { }
                            nx.Value = cp.X; ny.Value = cp.Y;
                        });
                        Row("창 안쪽 위치", Th.L("X", Th.FB), nx, Th.L("Y", Th.FB), ny, pick);
                        commit.Add(() => { A.X = nx.Value; A.Y = ny.Value; });
                    }
                    Row("횟수", Num(Math.Max(1, A.Count), 1, 100000, 1, v => A.Count = v));
                    Info("마우스를 움직이지 않고 창에 클릭을 보내요. 게임에서는 안 될 수 있어요.", Th.Warn);
                    break;
                case T.Delay:
                    Row("기다릴 시간", Num(A.Ms, 0, 86400000, 50, v => A.Ms = v, 150), Th.L("ms  (1000ms = 1초)", Th.FS, Th.Sub));
                    Row("랜덤으로 더 기다리기", Num(A.RandMs, 0, 3600000, 10, v => A.RandMs = v, 150), Th.L("ms  (0 ~ 이 값 사이로 매번 다르게)", Th.FS, Th.Sub));
                    Info("랜덤을 넣으면 매번 시간이 조금씩 달라져서 사람이 하는 것처럼 보여요.");
                    break;
                case T.Color:
                    {
                        var sw = new Swatch(40) { C = Color.FromArgb((A.Rgb >> 16) & 255, (A.Rgb >> 8) & 255, A.Rgb & 255) };
                        var hex = Txt("#" + (A.Rgb & 0xFFFFFF).ToString("X6"), v =>
                        {
                            try { A.Rgb = Convert.ToInt32(v.Trim().TrimStart('#'), 16) & 0xFFFFFF; } catch { }
                        }, 110);
                        hex.TextChanged += (s, e) => { try { int c = Convert.ToInt32(hex.Text.Trim().TrimStart('#'), 16); sw.C = Color.FromArgb((c >> 16) & 255, (c >> 8) & 255, c & 255); sw.Invalidate(); } catch { } };
                        PointRow("확인할 위치", () => Math.Max(0, A.X), () => Math.Max(0, A.Y), (x, y) => { A.X = x; A.Y = y; }, false,
                            (p, c) => { hex.Text = "#" + (c.ToArgb() & 0xFFFFFF).ToString("X6"); });
                        Row("찾을 색", sw, hex, Th.L("위치를 F8로 따면 색도 같이 들어가요", Th.FS, Th.Sub));
                        Row("허용 오차", Num(A.Tol, 0, 255, 1, v => A.Tol = v), Th.L("0 = 완전히 같은 색만", Th.FS, Th.Sub));
                        RegionRow();
                        Info("영역을 고르면 그 안 어디서든 이 색이 보이면 찾은 걸로 쳐요. 전체 화면이면 위 「확인할 위치」 한 점만 봐요.");
                        TimeoutRow();
                        ClickFoundRows();
                        BranchRows();
                    }
                    break;
                case T.Image:
                    {
                        var pic = new PictureBox { Size = new Size(Th.P(160), Th.P(90)), SizeMode = PictureBoxSizeMode.Zoom, BackColor = Th.Panel2, Margin = new Padding(Th.P(2)) };
                        var path = Txt(A.Path, v => A.Path = v, 240);
                        Action load = () =>
                        {
                            try
                            {
                                if (pic.Image != null) { pic.Image.Dispose(); pic.Image = null; }
                                if (File.Exists(path.Text)) using (var fs = new FileStream(path.Text, FileMode.Open, FileAccess.Read, FileShare.ReadWrite)) pic.Image = new Bitmap(Image.FromStream(fs));
                            }
                            catch { }
                        };
                        path.TextChanged += (s, e) => load();
                        var browse = new Btn("📁 파일", Th.Line);
                        browse.Click += (s, e) =>
                        {
                            using (var d = new OpenFileDialog { Filter = "이미지|*.png;*.bmp;*.jpg;*.jpeg;*.gif|모든 파일|*.*", InitialDirectory = Store.ImageDir })
                                if (d.ShowDialog(this) == DialogResult.OK) path.Text = d.FileName;
                        };
                        var cap = new Btn("✂ 화면에서 자르기", Th.Accent);
                        cap.Click += (s, e) =>
                        {
                            Rectangle r; Bitmap bm;
                            if (CaptureForm.Pick(this, "찾을 그림 부분을 드래그하세요", out r, out bm))
                            {
                                string f = Path.Combine(Store.ImageDir, "img_" + DateTime.Now.ToString("yyyyMMdd_HHmmss") + ".png");
                                bm.Save(f, System.Drawing.Imaging.ImageFormat.Png); bm.Dispose();
                                path.Text = f;
                            }
                        };
                        Row("이미지 파일", path, browse, cap);
                        Row("미리보기", pic);
                        load();
                        Row("일치율", Num(A.Thr, 50, 100, 1, v => A.Thr = v), Th.L("%  (낮추면 덜 비슷해도 찾음)", Th.FS, Th.Sub));
                        Row("색 오차", Num(A.Tol, 0, 120, 1, v => A.Tol = v), Th.L("화면 밝기가 조금 달라도 찾게", Th.FS, Th.Sub));
                        RegionRow();
                        Info("영역을 좁히면 훨씬 빨리 찾아요. PNG의 투명한 부분은 무시돼요.");
                        TimeoutRow();
                        ClickFoundRows();
                        BranchRows();
                    }
                    break;
                case T.Ocr:
                    {
                        var txt = Txt(A.Text, v => A.Text = v, 280);
                        Row("찾을 글자", txt);
                        Row("비교 방법", Cmb(new[] { "이 글자가 들어 있으면", "줄 전체가 똑같으면" }, Math.Min(1, A.Match), v => A.Match = v, 220));
                        RegionRow();
                        var readBtn = new Btn("📖 지금 화면 읽어보기", Th.Accent);
                        var readOut = new TextBox { Multiline = true, ReadOnly = true, ScrollBars = ScrollBars.Vertical, Width = Th.P(430), Height = Th.P(96), BackColor = Th.Panel2, ForeColor = Th.Sub, BorderStyle = BorderStyle.None, Font = Th.FS, Text = "「지금 화면 읽어보기」를 누르면 고른 영역에서 읽은 글자가 여기 나와요." };
                        readBtn.Click += (s, e) => ReadNow(readBtn, readOut, txt);
                        Row("시험", readBtn);
                        Row("", readOut);
                        Info("윈도우에 들어 있는 글자 인식을 써요 (한국어·영어). 띄어쓰기와 대소문자는 무시해요. 영역을 좁히면 빠르고 정확해요.");
                        TimeoutRow();
                        ClickFoundRows();
                        BranchRows();
                    }
                    break;
                case T.Window:
                    Row("창 제목 (일부)", Editable(WindowTitles(), A.Win2, v => A.Win2 = v, 360));
                    Row("할 일", Cmb(new[] { "찾아서 맨 앞으로 띄우기", "있는지 확인만" }, Math.Min(1, A.Mode), v => A.Mode = v, 220));
                    TimeoutRow();
                    BranchRows();
                    break;
                case T.LoopStart:
                    Row("반복 횟수", Num(A.Count, 0, 1000000, 1, v => A.Count = v), Th.L("0 = 무한 반복", Th.FS, Th.Sub));
                    Info("「반복 시작」과 「반복 끝」 사이의 줄들을 이 횟수만큼 되풀이해요. 안에 또 반복을 넣어도 돼요.");
                    break;
                case T.LoopEnd:
                    Info("바로 위에 있는 「반복 시작」으로 돌아가요. 설정할 건 없어요.");
                    break;
                case T.Label:
                    Row("라벨 이름", Txt(A.Label, v => A.Label = v, 220));
                    Info("「라벨로 이동」이나 색·이미지 찾기의 결과로 이 줄로 건너올 수 있어요.");
                    break;
                case T.Goto:
                    Row("이동할 라벨", Editable(labels, A.Label, v => A.Label = v, 220));
                    break;
                case T.Call:
                    Row("실행할 매크로", Editable(macros, A.Text, v => A.Text = v, 300));
                    Info("다른 매크로의 동작을 여기서 실행하고, 끝나면 다음 줄로 이어가요.");
                    break;
                case T.Stop:
                    Info("이 줄에 오면 매크로가 끝나요. (반복도 멈춰요)");
                    break;
                case T.Run:
                    {
                        var p = Txt(A.Path, v => A.Path = v, 330);
                        var b = new Btn("📁 찾기", Th.Line);
                        b.Click += (s, e) => { using (var d = new OpenFileDialog { Filter = "프로그램|*.exe;*.lnk;*.bat|모든 파일|*.*" }) if (d.ShowDialog(this) == DialogResult.OK) p.Text = d.FileName; };
                        Row("프로그램·파일·주소", p, b);
                        Row("추가 인자", Txt(A.Text, v => A.Text = v, 330));
                        Info("exe 파일, 문서, 인터넷 주소(https://...) 모두 돼요.");
                    }
                    break;
                case T.Sound:
                    Row("소리", Cmb(new[] { "삐 소리", "윈도우 알림음" }, Math.Min(1, A.Mode), v => A.Mode = v));
                    Row("삐 높이", Num(A.Count < 200 ? 880 : A.Count, 200, 5000, 20, v => A.Count = v), Th.L("Hz", Th.FS, Th.Sub));
                    Row("화면 알림 글자", Txt(A.Text, v => A.Text = v, 300));
                    Info("알림 글자를 쓰면 화면 오른쪽 위에 잠깐 떠요.");
                    break;
                case T.Comment:
                    Row("메모", Txt(A.Text, v => A.Text = v, 400, true));
                    Info("실행에는 영향 없는 설명 줄이에요.");
                    break;
            }
            Sep();
            Row("이 줄 건너뛰기", Sw(A.Off, v => A.Off = v), Th.L("켜면 실행할 때 이 줄은 안 해요", Th.FS, Th.Sub));
            body.ResumeLayout();
        }
    }
}
