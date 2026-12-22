using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.IO;
using System.Windows.Forms;

namespace KeyMacroPro
{
    class DarkColors : ProfessionalColorTable
    {
        public override Color MenuItemSelected { get { return Th.AccentDim; } }
        public override Color MenuItemBorder { get { return Th.Accent; } }
        public override Color MenuBorder { get { return Th.Line; } }
        public override Color ToolStripDropDownBackground { get { return Th.Panel; } }
        public override Color ImageMarginGradientBegin { get { return Th.Panel; } }
        public override Color ImageMarginGradientMiddle { get { return Th.Panel; } }
        public override Color ImageMarginGradientEnd { get { return Th.Panel; } }
        public override Color SeparatorDark { get { return Th.Line; } }
        public override Color SeparatorLight { get { return Th.Line; } }
        public override Color MenuItemSelectedGradientBegin { get { return Th.AccentDim; } }
        public override Color MenuItemSelectedGradientEnd { get { return Th.AccentDim; } }
        public override Color MenuItemPressedGradientBegin { get { return Th.Panel2; } }
        public override Color MenuItemPressedGradientEnd { get { return Th.Panel2; } }
    }

    class MainForm : Form
    {
        public static MainForm Instance;
        readonly Store st;
        readonly Engine eng;
        readonly Hooks hooks = new Hooks();
        readonly Hud hud = new Hud();
        NotifyIcon tray;
        Settings S { get { return st.Settings; } }

        Panel content;
        readonly Dictionary<string, Control> pages = new Dictionary<string, Control>();
        readonly List<Btn> tabBtns = new List<Btn>();
        string curPage = "";
        Label pill, status;
        Switch watchSw;
        DataGridView mGrid, aGrid;
        Macro Sel;
        LogPage logPage;
        List<Act> clip = new List<Act>();
        readonly HashSet<int> downKeys = new HashSet<int>();
        Action<Point, Color> pickCb; Form pickDlg; FormWindowState pickState;
        volatile Macro stepMacro; volatile int stepIdx = -1; int shownStep = -1;
        readonly Timer ui = new Timer(), saveT = new Timer();
        bool loading, keepTaskbar;
        Btn runBtn, recBtn;
        Floating fl; BarPage barPage;
        string lastNote = ""; DateTime noteTime;

        // 매크로 설정 칸
        TextBox mName; KeyBox mKey; ComboBox mKeyMode, mWin, mTrig; NumBox mRepeat, mRepDelay, mSpeed; Switch mTogether, mEnabled;
        Flow trigFlow; Label selTitle;

        public MainForm()
        {
            Instance = this;
            st = Store.Load();
            Th.SetTheme(S.Theme);
            Input.ScanMode = S.ScanCode;
            eng = new Engine(st);
            fl = new Floating(this, st, eng);

            Text = "키 매크로 PRO";
            BackColor = Th.Bg; ForeColor = Th.Text; Font = Th.F;
            Size = new Size(Th.P(Math.Max(900, S.W)), Th.P(Math.Max(600, S.H)));
            MinimumSize = new Size(Th.P(860), Th.P(560));
            StartPosition = FormStartPosition.CenterScreen;
            KeyPreview = true;
            TopMost = S.TopMost;
            try { Icon = Icon.ExtractAssociatedIcon(Application.ExecutablePath); } catch { }

            BuildShell();
            BuildMacroPage();
            barPage = new BarPage(this, st, eng, fl);
            barPage.Build(Page("막대"));
            fl.Changed += () => { if (curPage == "막대") barPage.Refresh(); };
            BuildClickerPage();
            BuildToolsPage();
            logPage = new LogPage(this, st);
            logPage.Build(Page("기록"));
            BuildSettingsPage();
            BuildHelpPage();
            ShowPage("매크로");

            eng.OnChanged += () => { try { BeginInvoke((Action)UpdateRunState); } catch { } };
            eng.OnNote += s => { try { BeginInvoke((Action)(() => Note(s, true))); } catch { } };
            eng.OnAlert += (t, d) => { try { BeginInvoke((Action)(() => ShowAlert(t, d))); } catch { } };
            eng.OnStep += (m, i) => { stepMacro = m; stepIdx = i; };

            // 감시 스레드에서 불림 → 할 일만 골라 화면 스레드로 넘김 (감시 스레드는 바로 돌려보냄)
            hooks.Key = (vk, down, time) => Later(() => OnKey(vk, down, time));
            hooks.Mouse = (msg, x, y, data, time) =>
            {
                bool rec = eng.Rec.On || (fl != null && fl.Recording);
                if (msg == 0x200 && !rec) return;   // 그냥 움직임은 녹화 중일 때만
                Later(() => OnMouse(msg, x, y, data, time));
            };
            // 과녁 녹화는 원격 조종(AnyDesk 등)으로 누른 것도 기록 — 녹화 중엔 이 프로그램이 직접 누르는 일이 없음
            hooks.MouseInjected = (msg, x, y, time) =>
            {
                if (msg == 0x200 || fl == null || !fl.Recording || eng.AnyRunning) return;
                Later(() => { if (fl.Recording) fl.RecMouse(msg, x, y, time); });
            };

            ui.Interval = 120; ui.Tick += (s, e) => Tick(); ui.Start();
            saveT.Interval = 700; saveT.Tick += (s, e) => { saveT.Stop(); st.Save(); if (Store.LastError.Length > 0) Note("저장 실패: " + Store.LastError, true); };

            tray = new NotifyIcon { Icon = Icon ?? SystemIcons.Application, Text = "키 매크로 PRO", Visible = true };
            var tm = new ContextMenuStrip { Renderer = new ToolStripProfessionalRenderer(new DarkColors()), BackColor = Th.Panel, ForeColor = Th.Text, Font = Th.F };
            tm.Items.Add("열기", null, (s, e) => RestoreFromTray());
            tm.Items.Add("도구 막대 열기 / 닫기", null, (s, e) => { if (fl.Shown) fl.CloseBar(); else fl.ShowBar(); });
            tm.Items.Add("■ 전체 정지", null, (s, e) => StopAll());
            tm.Items.Add(new ToolStripSeparator());
            tm.Items.Add("종료", null, (s, e) => { tray.Visible = false; Close(); });
            tray.ContextMenuStrip = tm;
            tray.BalloonTipClicked += (s, e) => { if (alertOpen) OpenPage("기록"); alertOpen = false; };
            tray.DoubleClick += (s, e) => RestoreFromTray();

            RefreshMacros();
            if (st.Macros.Count > 0) SelectMacro(st.Macros[0]);
            Shown += (s, e) =>
            {
                if (S.BarOn) fl.ShowBar();
                if (Program.JustUpdated) Note("업데이트 완료! 지금 버전 " + Updater.Current, true);
                if (Store.BrokenFile != null) Ask.Yes("매크로 파일을 못 읽었어요", "macros.json이 망가져서 예시 매크로로 시작했어요.\n원래 파일은 아래에 따로 남겨 뒀어요:\n" + Store.BrokenFile, "확인");
                int today = (int)(DateTime.Now - new DateTime(2020, 1, 1)).TotalDays;
                if (S.AutoUpdate && S.LastUpdateDay != today)
                {
                    var t = new Timer { Interval = 4000 };
                    t.Tick += (a, b) => { t.Stop(); t.Dispose(); Updater.Check(this, false); };
                    t.Start();
                }
            };
        }


        // ---- 다른 창에서 쓰는 것들 ----
        public void MarkDirty() { Dirty(); }
        public void SaveNow() { st.Save(); }
        public ContextMenuStrip PopMenu() { return DarkMenu(); }
        public void ShowNote(string s) { Note(s, true); }
        public void OpenPage(string name) { RestoreFromTray(); ShowPage(name); }
        public void UpdateChecked() { S.LastUpdateDay = (int)(DateTime.Now - new DateTime(2020, 1, 1)).TotalDays; Dirty(); }
        public void QuitForUpdate()
        {
            eng.StopAll();
            st.Save();
            hooks.Dispose();
            if (tray != null) tray.Visible = false;
            Environment.Exit(0);
        }

        protected override void OnHandleCreated(EventArgs e)
        {
            base.OnHandleCreated(e);
            if (Th.Dark) Native.DarkTitleBar(Handle);
            if (!hooks.Install()) Note("단축키 감시를 켜지 못했어요 (윈도우에서만 동작)", false);
        }

        protected override void OnFormClosing(FormClosingEventArgs e)
        {
            eng.StopAll();
            if (WindowState == FormWindowState.Normal) { S.W = (int)(Width / Th.Scale); S.H = (int)(Height / Th.Scale); }
            st.Save();
            hooks.Dispose();
            Ocr.Shutdown();
            if (tray != null) tray.Visible = false;
            base.OnFormClosing(e);
        }

        protected override void OnResize(EventArgs e)
        {
            base.OnResize(e);
            if (WindowState == FormWindowState.Normal || WindowState == FormWindowState.Maximized) keepTaskbar = false;
            if (WindowState == FormWindowState.Minimized && S.Tray && pickCb == null && !eng.Rec.On && !CaptureForm.Busy && !keepTaskbar && tray != null)
            {
                Hide();
                tray.ShowBalloonTip(1500, "키 매크로 PRO", "알림 영역에서 계속 실행 중이에요. 단축키는 그대로 쓸 수 있어요.", ToolTipIcon.Info);
            }
        }

        // 멈추면 알림: 소리 + 윈도우 알림 (누르면 실행 기록)
        bool alertOpen;
        void ShowAlert(string title, string text)
        {
            try { System.Media.SystemSounds.Exclamation.Play(); } catch { }
            Note(title, true);
            try { if (tray != null) { tray.Visible = true; alertOpen = true; tray.ShowBalloonTip(10000, title, text, ToolTipIcon.Warning); } } catch { }
            try { if (!Visible || WindowState == FormWindowState.Minimized) Native.FlashWindow(Handle); } catch { }
        }

        // 실행 중 화면 꺼짐·절전 막기
        bool awake;
        void SyncAwake()
        {
            bool want = S.KeepAwake && (eng.AnyRunning || eng.Rec.On || (fl != null && fl.Recording));
            if (want == awake) return;
            awake = want;
            const uint CONT = 0x80000000, SYS = 0x1, DISP = 0x2;
            try { Native.SetThreadExecutionState(want ? CONT | SYS | DISP : CONT); } catch { }
        }

        void RestoreFromTray() { Show(); WindowState = FormWindowState.Normal; Activate(); }

        void Dirty() { saveT.Stop(); saveT.Start(); }

        // ===================== 틀 =====================
        void BuildShell()
        {
            content = new Panel { Dock = DockStyle.Fill, BackColor = Th.Bg, Padding = new Padding(Th.P(10)) };
            Controls.Add(content);

            var tabs = new Panel { Dock = DockStyle.Top, Height = Th.P(46), BackColor = Th.Bg, Padding = new Padding(Th.P(10), Th.P(6), Th.P(10), 0) };
            var tf = new Flow { Dock = DockStyle.Fill, AutoSize = false };
            foreach (var n in new[] { "매크로", "막대", "연타", "도구", "기록", "설정", "도움말" })
            {
                string name = n;
                string icon = n == "매크로" ? "▤  " : n == "막대" ? "◉  " : n == "연타" ? "⚡  " : n == "도구" ? "✛  " : n == "기록" ? "☰  " : n == "설정" ? "⚙  " : "?  ";
                var b = new Btn(icon + n, Th.Bg, 110) { Tag = n, Height = Th.P(36) };
                b.Click += (s, e) => ShowPage(name);
                tabBtns.Add(b); tf.Controls.Add(b);
            }
            tabs.Controls.Add(tf);
            tabs.Paint += (s, e) => { using (var p = new Pen(Th.Line)) e.Graphics.DrawLine(p, 0, tabs.Height - 1, tabs.Width, tabs.Height - 1); };
            Controls.Add(tabs);

            var head = new Panel { Dock = DockStyle.Top, Height = Th.P(62), BackColor = Th.Panel, Padding = new Padding(Th.P(16), Th.P(10), Th.P(12), Th.P(10)) };
            var logo = new Label { Text = "⌨ 키 매크로 PRO", Font = Th.FT, ForeColor = Th.Text, AutoSize = true, Location = new Point(Th.P(16), Th.P(8)) };
            var sub = new Label { Text = "단축키로 실행 · 전체 정지 " + KeyName.Base(S.StopVk) + " · 녹화 " + KeyName.Base(S.RecVk), Font = Th.FS, ForeColor = Th.Sub, AutoSize = true, Location = new Point(Th.P(19), Th.P(36)) };
            var right = new FlowLayoutPanel { Dock = DockStyle.Right, FlowDirection = FlowDirection.RightToLeft, AutoSize = true, BackColor = Color.Transparent, WrapContents = false };
            var stop = new Btn("■ 전체 정지 (" + KeyName.Base(S.StopVk) + ")", Th.Bad) { Height = Th.P(38) };
            stop.Click += (s, e) => StopAll();
            pill = new Label { AutoSize = false, Size = new Size(Th.P(150), Th.P(38)), TextAlign = ContentAlignment.MiddleCenter, Font = Th.FB, ForeColor = Th.Text, BackColor = Th.Panel2, Margin = new Padding(Th.P(8), Th.P(3), Th.P(8), 0), Text = "● 대기 중" };
            watchSw = new Switch(S.Watch) { Margin = new Padding(Th.P(4), Th.P(10), Th.P(2), 0) };
            watchSw.Changed += (s, e) => { S.Watch = watchSw.On; Dirty(); Note(S.Watch ? "자동 시작 감시를 켰어요 (예약·색·이미지 조건)" : "자동 시작 감시를 껐어요", false); };
            var wl = new Label { Text = "자동 시작 감시", AutoSize = true, ForeColor = Th.Sub, Font = Th.FS, Margin = new Padding(Th.P(8), Th.P(13), 0, 0) };
            right.Controls.Add(stop); right.Controls.Add(pill); right.Controls.Add(watchSw); right.Controls.Add(wl);
            head.Controls.Add(right); head.Controls.Add(logo); head.Controls.Add(sub);
            Controls.Add(head);

            var bar = new Panel { Dock = DockStyle.Bottom, Height = Th.P(28), BackColor = Th.Panel, Padding = new Padding(Th.P(12), 0, Th.P(12), 0) };
            status = new Label { Dock = DockStyle.Fill, TextAlign = ContentAlignment.MiddleLeft, ForeColor = Th.Sub, Font = Th.FS, Text = "준비됐어요. 매크로를 고르고 시작 키를 누르면 실행돼요." };
            bar.Controls.Add(status);
            Controls.Add(bar);
        }

        void ShowPage(string name)
        {
            curPage = name;
            foreach (var kv in pages) kv.Value.Visible = kv.Key == name;
            if (name == "막대" && barPage != null) barPage.Refresh();
            if (logPage != null) { if (name == "기록") logPage.Show(); else logPage.Visible = false; }
            foreach (var b in tabBtns)
            {
                bool on = (string)b.Tag == name;
                b.SetColor(on ? Th.Accent : Th.Bg);
                b.ForeColor = on ? Th.On(Th.Accent) : Th.Sub;
            }
        }

        Control Page(string name)
        {
            var p = new Panel { Dock = DockStyle.Fill, BackColor = Th.Bg, Visible = false };
            pages[name] = p;
            content.Controls.Add(p);
            return p;
        }

        static TableLayoutPanel Form2()
        {
            var t = new TableLayoutPanel { ColumnCount = 2, AutoSize = true, AutoSizeMode = AutoSizeMode.GrowAndShrink, Dock = DockStyle.Top, BackColor = Color.Transparent };
            t.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, Th.P(120)));
            t.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
            return t;
        }
        static void AddRow(TableLayoutPanel t, string label, params Control[] cs)
        {
            var l = Th.L(label, Th.F, Th.Sub); l.Margin = new Padding(0, Th.P(9), Th.P(4), 0);
            var f = new Flow().Add(cs);
            t.RowCount++;
            t.Controls.Add(l, 0, t.RowCount - 1);
            t.Controls.Add(f, 1, t.RowCount - 1);
        }

        // ===================== 매크로 페이지 =====================
        void BuildMacroPage()
        {
            var page = Page("매크로");
            var split = new TableLayoutPanel { Dock = DockStyle.Fill, ColumnCount = 2, RowCount = 1, BackColor = Th.Bg };
            split.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 43));
            split.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 57));
            split.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
            page.Controls.Add(split);

            var left = new TableLayoutPanel { Dock = DockStyle.Fill, RowCount = 2, ColumnCount = 1, Margin = new Padding(0, 0, Th.P(6), 0), BackColor = Th.Bg };
            left.RowStyles.Add(new RowStyle(SizeType.Percent, 48));
            left.RowStyles.Add(new RowStyle(SizeType.Percent, 52));
            split.Controls.Add(left, 0, 0);

            // --- 매크로 목록 ---
            var listCard = new Card("매크로 목록") { Dock = DockStyle.Fill, Margin = new Padding(0, 0, 0, Th.P(6)) };
            mGrid = new DataGridView { Dock = DockStyle.Fill };
            Th.StyleGrid(mGrid);
            mGrid.MultiSelect = false;
            mGrid.Columns.Add("on", "켜기"); mGrid.Columns.Add("key", "시작 키"); mGrid.Columns.Add("name", "이름");
            mGrid.Columns.Add("rep", "반복"); mGrid.Columns.Add("state", "상태");
            mGrid.Columns[0].FillWeight = 14; mGrid.Columns[1].FillWeight = 26; mGrid.Columns[2].FillWeight = 50; mGrid.Columns[3].FillWeight = 16; mGrid.Columns[4].FillWeight = 22;
            mGrid.Columns[0].DefaultCellStyle.Alignment = DataGridViewContentAlignment.MiddleCenter;
            mGrid.Columns[1].DefaultCellStyle.Font = Th.FB;
            mGrid.Columns[1].DefaultCellStyle.ForeColor = Th.Info;
            foreach (DataGridViewColumn c in mGrid.Columns) c.SortMode = DataGridViewColumnSortMode.NotSortable;
            mGrid.SelectionChanged += (s, e) =>
            {
                if (loading || mGrid.SelectedRows.Count == 0) return;
                var m = mGrid.SelectedRows[0].Tag as Macro;
                if (m != null && m != Sel) SelectMacro(m);
            };
            mGrid.CellClick += (s, e) =>
            {
                if (e.RowIndex < 0) return;
                var m = mGrid.Rows[e.RowIndex].Tag as Macro;
                if (m == null) return;
                if (e.ColumnIndex == 0) { m.Enabled = !m.Enabled; Dirty(); RefreshMacros(); if (m == Sel) { loading = true; mEnabled.On = m.Enabled; loading = false; } }
                else if (e.ColumnIndex == 4) { eng.Toggle(m); }
            };
            mGrid.CellFormatting += (s, e) =>
            {
                if (e.RowIndex < 0) return;
                var m = mGrid.Rows[e.RowIndex].Tag as Macro;
                if (m == null) return;
                if (e.ColumnIndex == 0) { e.CellStyle.ForeColor = m.Enabled ? Th.Good : Th.Sub; }
                if (e.ColumnIndex == 4) { e.CellStyle.ForeColor = eng.IsRunning(m) ? Th.Good : Th.Sub; e.CellStyle.Font = Th.FB; }
                if (!m.Enabled && e.ColumnIndex != 0) e.CellStyle.ForeColor = Th.Sub;
            };
            var mt = new Flow { Dock = DockStyle.Top };
            var bAdd = new Btn("+ 새 매크로", Th.Accent); bAdd.Click += (s, e) => NewMacro();
            var bCopy = new Btn("복사", Th.Line); bCopy.Click += (s, e) => { if (Sel == null) return; var c = Sel.Clone(); c.Name = Sel.Name + " 복사"; c.Vk = 0; st.Macros.Insert(st.Macros.IndexOf(Sel) + 1, c); Dirty(); RefreshMacros(); SelectMacro(c); };
            var bDel = new Btn("삭제", Th.Line); bDel.Click += (s, e) => DeleteMacro();
            var bUp = new Btn("▲", Th.Line, 36); bUp.Click += (s, e) => MoveMacro(-1);
            var bDn = new Btn("▼", Th.Line, 36); bDn.Click += (s, e) => MoveMacro(1);
            var bIo = new Btn("파일 ▾", Th.Line);
            var io = DarkMenu();
            io.Items.Add("매크로 가져오기...", null, (s, e) => ImportMacros());
            io.Items.Add("선택한 매크로 내보내기...", null, (s, e) => ExportMacros(false));
            io.Items.Add("전체 내보내기 (백업)...", null, (s, e) => ExportMacros(true));
            bIo.Click += (s, e) => io.Show(bIo, new Point(0, bIo.Height));
            mt.Add(bAdd, bCopy, bDel, bUp, bDn, bIo);
            listCard.Controls.Add(mGrid); listCard.Controls.Add(mt);
            left.Controls.Add(listCard, 0, 0);

            // --- 매크로 설정 ---
            var setCard = new Card("선택한 매크로 설정") { Dock = DockStyle.Fill };
            // 제목이 같이 밀려 겹치지 않게, 스크롤은 안쪽 칸에서만
            var setScroll = new Panel { Dock = DockStyle.Fill, AutoScroll = true, BackColor = Th.Panel };
            var t = Form2();
            mName = Th.Box("", 230);
            mName.TextChanged += (s, e) => { if (loading || Sel == null) return; Sel.Name = mName.Text; Dirty(); UpdateMacroRow(Sel); };
            mEnabled = new Switch(true);
            mEnabled.Changed += (s, e) => { if (loading || Sel == null) return; Sel.Enabled = mEnabled.On; Dirty(); UpdateMacroRow(Sel); };
            AddRow(t, "이름", mName);
            AddRow(t, "사용", mEnabled, Th.L("끄면 시작 키를 눌러도 실행 안 함", Th.FS, Th.Sub));
            mKey = new KeyBox(0, 170);
            mKey.Changed += (s, e) => { if (loading || Sel == null) return; Sel.Vk = mKey.Vk; Sel.Ctrl = mKey.Ctrl; Sel.Shift = mKey.Shift; Sel.Alt = mKey.Alt; Dirty(); UpdateMacroRow(Sel); WarnKey(Sel); };
            AddRow(t, "시작 키", mKey, Th.L("칸 누르고 키 입력", Th.FS, Th.Sub));
            mKeyMode = Th.Combo(new[] { "누르면 시작 / 한 번 더 누르면 정지", "누르고 있는 동안만 실행", "누를 때마다 처음부터 다시" }, 0, 250);
            mKeyMode.SelectedIndexChanged += (s, e) => { if (loading || Sel == null) return; Sel.KeyMode = mKeyMode.SelectedIndex; Dirty(); };
            AddRow(t, "키 방식", mKeyMode);
            mRepeat = new NumBox(1, 0, 1000000, 1, 120);
            mRepeat.Changed += (s, e) => { if (loading || Sel == null) return; Sel.Repeat = mRepeat.Value; Dirty(); UpdateMacroRow(Sel); };
            AddRow(t, "반복 횟수", mRepeat, Th.L("0 = 멈출 때까지", Th.FS, Th.Sub));
            mRepDelay = new NumBox(0, 0, 3600000, 50, 120);
            mRepDelay.Changed += (s, e) => { if (loading || Sel == null) return; Sel.RepeatDelay = mRepDelay.Value; Dirty(); };
            AddRow(t, "반복 사이 쉬기", mRepDelay, Th.L("ms", Th.FS, Th.Sub));
            mSpeed = new NumBox(100, 10, 1000, 10, 120);
            mSpeed.Changed += (s, e) => { if (loading || Sel == null) return; Sel.Speed = mSpeed.Value; Dirty(); };
            AddRow(t, "속도", mSpeed, Th.L("% (200 = 2배 빠르게)", Th.FS, Th.Sub));
            mTogether = new Switch(false);
            mTogether.Changed += (s, e) => { if (loading || Sel == null) return; Sel.Together = mTogether.On; Dirty(); };
            AddRow(t, "동시 실행", mTogether, Th.L("켜면 다른 매크로가 돌 때도 같이 실행", Th.FS, Th.Sub));
            mWin = new ComboBox { DropDownStyle = ComboBoxStyle.DropDown, Width = Th.P(190), FlatStyle = FlatStyle.Flat, BackColor = Th.Panel2, ForeColor = Th.Text };
            mWin.DropDown += (s, e) => { var cur = mWin.Text; mWin.Items.Clear(); mWin.Items.Add(""); foreach (var w in Titles()) mWin.Items.Add(w); mWin.Text = cur; };
            mWin.TextChanged += (s, e) => { if (loading || Sel == null) return; Sel.OnlyWindow = mWin.Text.Trim(); Dirty(); };
            AddRow(t, "이 창에서만", mWin, Th.L("비우면 어디서나", Th.FS, Th.Sub));
            mTrig = Th.Combo(new[] { "없음 (키로만 시작)", "정해진 시각에", "화면 색이 보이면", "화면에 이미지가 보이면" }, 0, 230);
            mTrig.SelectedIndexChanged += (s, e) => { if (loading || Sel == null) return; Sel.Trig = mTrig.SelectedIndex; Dirty(); BuildTrig(); };
            AddRow(t, "자동 시작", mTrig);
            trigFlow = new Flow();
            AddRow(t, "", trigFlow);
            setScroll.Controls.Add(t);
            setCard.Controls.Add(setScroll);
            left.Controls.Add(setCard, 0, 1);

            // --- 동작 목록 ---
            var actCard = new Card("동작 목록") { Dock = DockStyle.Fill, Margin = new Padding(Th.P(6), 0, 0, 0) };
            aGrid = new DataGridView { Dock = DockStyle.Fill };
            Th.StyleGrid(aGrid);
            aGrid.Columns.Add("n", "#"); aGrid.Columns.Add("t", "동작"); aGrid.Columns.Add("d", "내용");
            aGrid.Columns[0].FillWeight = 9; aGrid.Columns[1].FillWeight = 26; aGrid.Columns[2].FillWeight = 80;
            aGrid.Columns[0].DefaultCellStyle.ForeColor = Th.Sub;
            aGrid.Columns[0].DefaultCellStyle.Alignment = DataGridViewContentAlignment.MiddleCenter;
            aGrid.Columns[1].DefaultCellStyle.Font = Th.FB;
            foreach (DataGridViewColumn c in aGrid.Columns) c.SortMode = DataGridViewColumnSortMode.NotSortable;
            aGrid.CellDoubleClick += (s, e) => { if (e.RowIndex >= 0) EditAct(e.RowIndex); };
            aGrid.KeyDown += (s, e) =>
            {
                if (e.KeyCode == Keys.Delete) { DeleteActs(); e.Handled = true; }
                else if (e.KeyCode == Keys.Enter) { if (aGrid.CurrentRow != null) EditAct(aGrid.CurrentRow.Index); e.Handled = true; }
                else if (e.Control && e.KeyCode == Keys.C) { CopyActs(); e.Handled = true; }
                else if (e.Control && e.KeyCode == Keys.V) { PasteActs(); e.Handled = true; }
                else if (e.Control && e.KeyCode == Keys.D) { DuplicateActs(); e.Handled = true; }
                else if (e.Alt && e.KeyCode == Keys.Up) { MoveActs(-1); e.Handled = true; }
                else if (e.Alt && e.KeyCode == Keys.Down) { MoveActs(1); e.Handled = true; }
            };
            aGrid.CellFormatting += (s, e) =>
            {
                if (Sel == null || e.RowIndex < 0 || e.RowIndex >= Sel.Acts.Count) return;
                var a = Sel.Acts[e.RowIndex];
                if (e.ColumnIndex == 1) e.CellStyle.ForeColor = TypeColor(a.Type);
                if (a.Off) { e.CellStyle.ForeColor = Th.Line; e.CellStyle.Font = new Font(Th.F, FontStyle.Strikeout); }
                if (stepMacro == Sel && eng.IsRunning(Sel) && shownStep == e.RowIndex)
                { e.CellStyle.BackColor = Th.Text; e.CellStyle.ForeColor = Th.Bg; }
                if (e.ColumnIndex == 0 && stepMacro == Sel && eng.IsRunning(Sel) && shownStep == e.RowIndex) e.Value = "▶";
            };
            var menu = AddMenu();
            var at = new Flow { Dock = DockStyle.Top };
            var bA = new Btn("+ 동작 추가 ▾", Th.Accent); bA.Click += (s, e) => menu.Show(bA, new Point(0, bA.Height));
            var bW = new Btn("+ 대기", Th.Line); bW.Click += (s, e) => InsertAct(new Act { Type = T.Delay, Ms = 500 }, false);
            var bE = new Btn("수정", Th.Line); bE.Click += (s, e) => { if (aGrid.CurrentRow != null) EditAct(aGrid.CurrentRow.Index); };
            var bC = new Btn("복사", Th.Line); bC.Click += (s, e) => CopyActs();
            var bP = new Btn("붙여넣기", Th.Line); bP.Click += (s, e) => PasteActs();
            var bD = new Btn("삭제", Th.Line); bD.Click += (s, e) => DeleteActs();
            var bU = new Btn("▲", Th.Line, 36); bU.Click += (s, e) => MoveActs(-1);
            var bN = new Btn("▼", Th.Line, 36); bN.Click += (s, e) => MoveActs(1);
            var bO = new Btn("건너뛰기", Th.Line); bO.Click += (s, e) => ToggleOff();
            recBtn = new Btn("● 녹화 (" + KeyName.Base(S.RecVk) + ")", Th.Panel2); recBtn.Click += (s, e) => ToggleRecord(true);
            runBtn = new Btn("▶ 실행", Th.Good); runBtn.Click += (s, e) => { if (Sel != null) eng.Toggle(Sel); };
            at.Add(bA, bW, bE, bC, bP, bD, bU, bN, bO, recBtn, runBtn);
            selTitle = new Label { AutoSize = false, Dock = DockStyle.Bottom, Height = Th.P(26), Font = Th.FS, ForeColor = Th.Sub, BackColor = Th.Panel, TextAlign = ContentAlignment.MiddleLeft, AutoEllipsis = true };
            actCard.Controls.Add(aGrid); actCard.Controls.Add(at); actCard.Controls.Add(selTitle);
            split.Controls.Add(actCard, 1, 0);

            var gm = DarkMenu();
            gm.Items.Add("수정", null, (s, e) => { if (aGrid.CurrentRow != null) EditAct(aGrid.CurrentRow.Index); });
            gm.Items.Add("복사  Ctrl+C", null, (s, e) => CopyActs());
            gm.Items.Add("붙여넣기  Ctrl+V", null, (s, e) => PasteActs());
            gm.Items.Add("복제  Ctrl+D", null, (s, e) => DuplicateActs());
            gm.Items.Add("건너뛰기 켜기/끄기", null, (s, e) => ToggleOff());
            gm.Items.Add("여기서부터 실행 테스트", null, (s, e) => TestFrom());
            gm.Items.Add(new ToolStripSeparator());
            gm.Items.Add("삭제  Del", null, (s, e) => DeleteActs());
            aGrid.ContextMenuStrip = gm;
            aGrid.CellMouseDown += (s, e) =>
            {
                if (e.Button == MouseButtons.Right && e.RowIndex >= 0 && !aGrid.Rows[e.RowIndex].Selected)
                { aGrid.ClearSelection(); aGrid.Rows[e.RowIndex].Selected = true; aGrid.CurrentCell = aGrid.Rows[e.RowIndex].Cells[0]; }
            };
        }

        static Color TypeColor(string t) { return t == T.Comment ? Th.Sub : Th.Text; }

        ContextMenuStrip DarkMenu()
        {
            var m = new ContextMenuStrip { Renderer = new ToolStripProfessionalRenderer(new DarkColors()), BackColor = Th.Panel, ForeColor = Th.Text, Font = Th.F, ShowImageMargin = false };
            // 모든 메뉴 맨 아래에 「취소」
            m.Opening += (s, e) =>
            {
                var last = m.Items.Count > 0 ? m.Items[m.Items.Count - 1] : null;
                if (last != null && last.Text == "취소") return;
                m.Items.Add(new ToolStripSeparator());
                m.Items.Add("취소", null, (a, b) => m.Close());
            };
            return m;
        }

        ContextMenuStrip AddMenu()
        {
            var m = DarkMenu();
            foreach (var g in T.Groups)
            {
                var head = new ToolStripMenuItem(g[0]) { ForeColor = Th.Accent, Font = Th.FB };
                head.DropDown.BackColor = Th.Panel;
                ((ToolStripDropDownMenu)head.DropDown).ShowImageMargin = false;
                for (int i = 1; i < g.Length; i++)
                {
                    string type = g[i];
                    var it = new ToolStripMenuItem(T.Name(type)) { ForeColor = Th.Text };
                    it.Click += (s, e) => InsertAct(Default(type), true);
                    head.DropDownItems.Add(it);
                }
                m.Items.Add(head);
            }
            return m;
        }

        static Act Default(string type)
        {
            var a = new Act { Type = type };
            switch (type)
            {
                case T.Key: a.Vk = (int)Keys.Space; a.Ms = 30; break;
                case T.Click: a.Ms = 100; break;
                case T.Move: a.X = 500; a.Y = 500; a.Ms = 0; break;
                case T.Drag: a.X = 400; a.Y = 400; a.X2 = 600; a.Y2 = 400; a.Ms = 300; break;
                case T.Wheel: a.Count = -3; break;
                case T.Delay: a.Ms = 500; break;
                case T.Color: a.X = 0; a.Y = 0; a.Timeout = 0; break;
                case T.Image: a.Tol = 25; a.Timeout = 3000; break;
                case T.LoopStart: a.Count = 3; break;
                case T.Label: a.Label = "처음"; break;
                case T.Sound: a.Count = 880; break;
            }
            return a;
        }

        // ===================== 매크로 다루기 =====================
        void RefreshMacros()
        {
            loading = true;
            int first = mGrid.FirstDisplayedScrollingRowIndex;
            mGrid.Rows.Clear();
            foreach (var m in st.Macros)
            {
                int i = mGrid.Rows.Add(m.Enabled ? "●" : "○", KeyName.Of(m.Vk, m.Ctrl, m.Shift, m.Alt), m.Name, m.Repeat == 0 ? "∞" : m.Repeat.ToString(), eng.IsRunning(m) ? "▶ 실행 중" : "대기");
                mGrid.Rows[i].Tag = m;
                if (m == Sel) mGrid.Rows[i].Selected = true;
            }
            if (first >= 0 && first < mGrid.Rows.Count) mGrid.FirstDisplayedScrollingRowIndex = first;
            loading = false;
        }

        void UpdateMacroRow(Macro m)
        {
            foreach (DataGridViewRow r in mGrid.Rows)
                if (r.Tag == m)
                {
                    r.Cells[0].Value = m.Enabled ? "●" : "○";
                    r.Cells[1].Value = KeyName.Of(m.Vk, m.Ctrl, m.Shift, m.Alt);
                    r.Cells[2].Value = m.Name;
                    r.Cells[3].Value = m.Repeat == 0 ? "∞" : m.Repeat.ToString();
                    r.Cells[4].Value = eng.IsRunning(m) ? "▶ 실행 중" : "대기";
                }
        }

        void SelectMacro(Macro m)
        {
            Sel = m;
            loading = true;
            foreach (DataGridViewRow r in mGrid.Rows) r.Selected = r.Tag == m;
            if (m != null)
            {
                mName.Text = m.Name; mEnabled.On = m.Enabled;
                mKey.Set(m.Vk, m.Ctrl, m.Shift, m.Alt);
                mKeyMode.SelectedIndex = Math.Min(2, Math.Max(0, m.KeyMode));
                mRepeat.Value = m.Repeat; mRepDelay.Value = m.RepeatDelay; mSpeed.Value = m.Speed;
                mTogether.On = m.Together; mWin.Text = m.OnlyWindow ?? "";
                mTrig.SelectedIndex = Math.Min(3, Math.Max(0, m.Trig));
            }
            loading = false;
            BuildTrig();
            RefreshActs();
        }

        void BuildTrig()
        {
            trigFlow.Controls.Clear();
            var m = Sel;
            if (m == null || m.Trig == 0) { trigFlow.Visible = false; trigFlow.Size = new Size(1, 1); return; }
            trigFlow.Visible = true;
            if (m.Trig == 1)
            {
                var tb = Th.Box(m.TrigTime, 70);
                tb.TextChanged += (s, e) => { m.TrigTime = tb.Text.Trim(); Dirty(); };
                trigFlow.Add(Th.L("매일", Th.F, Th.Sub), tb, Th.L("에 시작 (예: 07:30, 24시간)", Th.FS, Th.Sub));
            }
            else if (m.Trig == 2)
            {
                var nx = new NumBox(m.TX, 0, 99999, 1, 110); var ny = new NumBox(m.TY, 0, 99999, 1, 110);
                var sw = new Swatch(30) { C = Color.FromArgb((m.TRgb >> 16) & 255, (m.TRgb >> 8) & 255, m.TRgb & 255) };
                var hx = Th.L("#" + m.TRgb.ToString("X6"), Th.FB);
                var tol = new NumBox(m.TTol, 0, 255, 1, 100);
                nx.Changed += (s, e) => { m.TX = nx.Value; Dirty(); };
                ny.Changed += (s, e) => { m.TY = ny.Value; Dirty(); };
                tol.Changed += (s, e) => { m.TTol = tol.Value; Dirty(); };
                var pick = new Btn("🎯 F8로 따기", Th.Accent);
                pick.Click += (s, e) => PickPoint(null, (p, c) =>
                {
                    m.TX = p.X; m.TY = p.Y; m.TRgb = c.ToArgb() & 0xFFFFFF; Dirty();
                    nx.Value = p.X; ny.Value = p.Y; sw.C = c; sw.Invalidate(); hx.Text = "#" + m.TRgb.ToString("X6");
                });
                trigFlow.Add(Th.L("X", Th.FB), nx, Th.L("Y", Th.FB), ny);
                trigFlow.SetFlowBreak(ny, true);
                trigFlow.Add(pick, sw, hx);
                trigFlow.SetFlowBreak(hx, true);
                trigFlow.Add(Th.L("색 오차", Th.FS, Th.Sub), tol);
            }
            else if (m.Trig == 3)
            {
                var path = Th.Box(m.TPath, 300);
                path.TextChanged += (s, e) => { m.TPath = path.Text; Dirty(); };
                var cap = new Btn("✂ 자르기", Th.Accent);
                cap.Click += (s, e) =>
                {
                    Rectangle r; Bitmap bm;
                    if (CaptureForm.Pick(this, "기다릴 그림 부분을 드래그하세요", out r, out bm))
                    {
                        string f = Path.Combine(Store.ImageDir, "trig_" + DateTime.Now.ToString("yyyyMMdd_HHmmss") + ".png");
                        bm.Save(f, System.Drawing.Imaging.ImageFormat.Png); bm.Dispose(); path.Text = f;
                    }
                };
                var thr = new NumBox(m.TThr, 50, 100, 1, 100);
                thr.Changed += (s, e) => { m.TThr = thr.Value; Dirty(); };
                trigFlow.Add(path);
                trigFlow.SetFlowBreak(path, true);
                trigFlow.Add(cap, Th.L("일치율 %", Th.FS, Th.Sub), thr);
            }
            var note = Th.L(S.Watch ? "✔ 자동 시작 감시가 켜져 있어요" : "⚠ 위쪽 「자동 시작 감시」를 켜야 동작해요", Th.FS, S.Watch ? Th.Good : Th.Warn);
            trigFlow.SetFlowBreak(trigFlow.Controls[trigFlow.Controls.Count - 1], true);
            trigFlow.Add(note);
            trigFlow.AutoSize = false;
            var ps = trigFlow.GetPreferredSize(new Size(Th.P(330), 0));
            trigFlow.Size = new Size(Math.Max(Th.P(330), ps.Width), ps.Height);
        }

        void WarnKey(Macro m)
        {
            if (m.Vk == 0) return;
            if (m.Vk == S.StopVk || m.Vk == S.RecVk || m.Vk == S.PickVk || m.Vk == S.ClickVk)
                Note("⚠ 이 키는 프로그램 기본 단축키와 겹쳐요. 다른 키를 쓰세요.", true);
            foreach (var o in st.Macros)
                if (o != m && o.Vk == m.Vk && o.Ctrl == m.Ctrl && o.Shift == m.Shift && o.Alt == m.Alt)
                { Note("⚠ \"" + o.Name + "\" 매크로와 시작 키가 같아요. 둘 다 같이 실행돼요.", true); break; }
        }

        void NewMacro()
        {
            var used = new HashSet<int>();
            foreach (var o in st.Macros) used.Add(o.Vk);
            int vk = 0;
            foreach (var k in new[] { Keys.F2, Keys.F3, Keys.F4, Keys.F5, Keys.F7, Keys.F9, Keys.F10 })
                if (!used.Contains((int)k)) { vk = (int)k; break; }
            var m = new Macro { Name = "매크로 " + (st.Macros.Count + 1), Vk = vk };
            st.Macros.Add(m); Dirty(); RefreshMacros(); SelectMacro(m);
            mName.Focus(); mName.SelectAll();
        }

        void DeleteMacro()
        {
            if (Sel == null) return;
            if (MessageBox.Show(this, "\"" + Sel.Name + "\" 매크로를 지울까요?", "삭제", MessageBoxButtons.YesNo, MessageBoxIcon.Question) != DialogResult.Yes) return;
            eng.Stop(Sel);
            int i = st.Macros.IndexOf(Sel);
            st.Macros.Remove(Sel);
            Dirty();
            Sel = null;
            RefreshMacros();
            if (st.Macros.Count > 0) SelectMacro(st.Macros[Math.Min(i, st.Macros.Count - 1)]); else SelectMacro(null);
        }

        void MoveMacro(int d)
        {
            if (Sel == null) return;
            int i = st.Macros.IndexOf(Sel), j = i + d;
            if (j < 0 || j >= st.Macros.Count) return;
            st.Macros.RemoveAt(i); st.Macros.Insert(j, Sel); Dirty(); RefreshMacros();
        }

        void ImportMacros()
        {
            using (var d = new OpenFileDialog { Filter = "키 매크로 PRO 파일|*.kmp;*.json|모든 파일|*.*" })
            {
                if (d.ShowDialog(this) != DialogResult.OK) return;
                var list = Store.MacrosFromJson(File.ReadAllText(d.FileName, System.Text.Encoding.UTF8));
                if (list.Count == 0) { Note("가져올 매크로가 없어요 (파일 형식 확인)", true); return; }
                foreach (var m in list) { if (m.Acts == null) m.Acts = new List<Act>(); st.Macros.Add(m); }
                Dirty(); RefreshMacros(); SelectMacro(list[0]);
                Note(list.Count + "개 매크로를 가져왔어요", true);
            }
        }

        void ExportMacros(bool all)
        {
            if (!all && Sel == null) return;
            using (var d = new SaveFileDialog { Filter = "키 매크로 PRO 파일|*.kmp", FileName = all ? "매크로_백업.kmp" : San(Sel.Name) + ".kmp" })
            {
                if (d.ShowDialog(this) != DialogResult.OK) return;
                var s = new Store { Settings = null, Macros = all ? st.Macros : new List<Macro> { Sel } };
                File.WriteAllText(d.FileName, Store.ToJson(s), System.Text.Encoding.UTF8);
                Note("저장했어요: " + d.FileName, true);
            }
        }
        static string San(string s) { foreach (var c in Path.GetInvalidFileNameChars()) s = s.Replace(c, '_'); return s; }

        // ===================== 동작 다루기 =====================
        void RefreshActs(int focus = -1)
        {
            aGrid.Rows.Clear();
            if (Sel == null) { selTitle.Text = "왼쪽에서 매크로를 고르거나 새로 만드세요."; return; }
            int depth = 0;
            for (int i = 0; i < Sel.Acts.Count; i++)
            {
                var a = Sel.Acts[i];
                if (a.Type == T.LoopEnd && depth > 0) depth--;
                string ind = new string(' ', depth * 3);
                aGrid.Rows.Add((i + 1).ToString(), ind + T.Name(a.Type), Desc.Of(a));
                if (a.Type == T.LoopStart) depth++;
            }
            long total = 0;
            foreach (var a in Sel.Acts) if (!a.Off && a.Type == T.Delay) total += a.Ms;
            selTitle.Text = "\"" + Sel.Name + "\" · " + Sel.Acts.Count + "줄 · 대기 합계 약 " + (total / 1000.0).ToString("0.#") +
                            "초   |   더블클릭: 수정 · Del: 삭제 · Ctrl+C/V: 복사·붙여넣기 · Alt+↑↓: 순서";
            aGrid.ClearSelection();
            if (focus >= 0 && focus < aGrid.Rows.Count)
            {
                aGrid.Rows[focus].Selected = true;
                aGrid.CurrentCell = aGrid.Rows[focus].Cells[0];
            }
        }

        List<int> SelectedActs()
        {
            var l = new List<int>();
            foreach (DataGridViewRow r in aGrid.SelectedRows) l.Add(r.Index);
            l.Sort();
            return l;
        }

        List<string> LabelsOf(Macro m)
        {
            var l = new List<string>();
            if (m != null) foreach (var a in m.Acts) if (a.Type == T.Label && !string.IsNullOrEmpty(a.Label) && !l.Contains(a.Label)) l.Add(a.Label);
            return l;
        }
        List<string> MacroNames() { var l = new List<string>(); foreach (var m in st.Macros) if (m != Sel) l.Add(m.Name); return l; }

        void InsertAct(Act a, bool edit)
        {
            if (Sel == null) NewMacro();
            if (edit)
            {
                using (var d = new ActDialog(a, LabelsOf(Sel), MacroNames()))
                {
                    if (d.ShowDialog(this) != DialogResult.OK) return;
                    a = d.A;
                }
            }
            var sel = SelectedActs();
            int at = sel.Count > 0 ? sel[sel.Count - 1] + 1 : Sel.Acts.Count;
            Sel.Acts.Insert(at, a);
            Dirty(); RefreshActs(at);
        }

        void EditAct(int i)
        {
            if (Sel == null || i < 0 || i >= Sel.Acts.Count) return;
            using (var d = new ActDialog(Sel.Acts[i], LabelsOf(Sel), MacroNames()))
            {
                if (d.ShowDialog(this) != DialogResult.OK) return;
                Sel.Acts[i] = d.A;
            }
            Dirty(); RefreshActs(i);
        }

        void DeleteActs()
        {
            var sel = SelectedActs();
            if (Sel == null || sel.Count == 0) return;
            for (int k = sel.Count - 1; k >= 0; k--) Sel.Acts.RemoveAt(sel[k]);
            Dirty(); RefreshActs(Math.Min(sel[0], Sel.Acts.Count - 1));
        }

        void CopyActs()
        {
            var sel = SelectedActs();
            if (Sel == null || sel.Count == 0) return;
            clip = new List<Act>();
            foreach (var i in sel) clip.Add(Sel.Acts[i].Clone());
            Note(clip.Count + "줄 복사했어요. 다른 매크로에도 붙여넣을 수 있어요.", false);
        }

        void PasteActs()
        {
            if (Sel == null || clip.Count == 0) return;
            var sel = SelectedActs();
            int at = sel.Count > 0 ? sel[sel.Count - 1] + 1 : Sel.Acts.Count;
            for (int k = 0; k < clip.Count; k++) Sel.Acts.Insert(at + k, clip[k].Clone());
            Dirty(); RefreshActs(at);
        }

        void DuplicateActs() { CopyActs(); PasteActs(); }

        void MoveActs(int d)
        {
            var sel = SelectedActs();
            if (Sel == null || sel.Count == 0) return;
            if (d < 0 && sel[0] == 0) return;
            if (d > 0 && sel[sel.Count - 1] >= Sel.Acts.Count - 1) return;
            var items = new List<Act>();
            foreach (var i in sel) items.Add(Sel.Acts[i]);
            for (int k = sel.Count - 1; k >= 0; k--) Sel.Acts.RemoveAt(sel[k]);
            int at = sel[0] + d;
            Sel.Acts.InsertRange(at, items);
            Dirty(); RefreshActs();
            aGrid.ClearSelection();
            for (int k = 0; k < items.Count; k++) aGrid.Rows[at + k].Selected = true;
            aGrid.CurrentCell = aGrid.Rows[at].Cells[0];
            for (int k = 0; k < items.Count; k++) aGrid.Rows[at + k].Selected = true;
        }

        void ToggleOff()
        {
            var sel = SelectedActs();
            if (Sel == null || sel.Count == 0) return;
            bool v = !Sel.Acts[sel[0]].Off;
            foreach (var i in sel) Sel.Acts[i].Off = v;
            Dirty(); RefreshActs(sel[0]);
        }

        void TestFrom()
        {
            var sel = SelectedActs();
            if (Sel == null || sel.Count == 0) return;
            var t = Sel.Clone();
            t.Name = Sel.Name + " (테스트)"; t.Repeat = 1; t.Together = true;
            t.Acts = t.Acts.GetRange(sel[0], t.Acts.Count - sel[0]);
            keepTaskbar = true;
            WindowState = FormWindowState.Minimized;
            var timer = new Timer { Interval = 500 };
            timer.Tick += (s, e) => { timer.Stop(); timer.Dispose(); eng.Start(t); };
            timer.Start();
        }

        // ===================== 녹화 =====================
        void ToggleRecord(bool fromButton)
        {
            if (!eng.Rec.On)
            {
                if (Sel == null) NewMacro();
                eng.StopAll();
                eng.Rec.Start(Sel);
                recBtn.Text = "■ 녹화 끝 (" + KeyName.Base(S.RecVk) + ")";
                hud.Show("● 녹화 중 — " + KeyName.Base(S.RecVk) + " 누르면 끝", Th.Bad);
                if (fromButton) WindowState = FormWindowState.Minimized;
                Note("녹화를 시작했어요. 끝내려면 " + KeyName.Base(S.RecVk) + "를 누르세요.", false);
            }
            else
            {
                var target = eng.Rec.Target;
                var acts = eng.Rec.Finish();
                recBtn.Text = "● 녹화 (" + KeyName.Base(S.RecVk) + ")";
                hud.Hide();
                if (target != null && st.Macros.Contains(target) && acts.Count > 0)
                {
                    int at = target.Acts.Count;
                    if (target == Sel) { var sel = SelectedActs(); if (sel.Count > 0) at = sel[sel.Count - 1] + 1; }
                    target.Acts.InsertRange(at, acts);
                    Dirty();
                    if (target != Sel) SelectMacro(target); else RefreshActs(at);
                }
                RestoreFromTray();
                Note(acts.Count > 0 ? "녹화 끝! " + acts.Count + "줄이 추가됐어요." : "녹화된 동작이 없어요.", false);
            }
        }

        // ===================== 단축키 =====================
        bool ModsOk(bool c, bool s, bool a)
        {
            if (!c && !s && !a) return true;
            try
            {
                bool dc = (Native.GetAsyncKeyState((int)Keys.ControlKey) & 0x8000) != 0;
                bool ds = (Native.GetAsyncKeyState((int)Keys.ShiftKey) & 0x8000) != 0;
                bool da = (Native.GetAsyncKeyState((int)Keys.Menu) & 0x8000) != 0;
                return dc == c && ds == s && da == a;
            }
            catch { return false; }
        }

        void OnMouse(int msg, int x, int y, int data, int time)
        {
            if (eng.Rec.On) eng.Rec.Mouse(msg, x, y, data, time);
            if (fl != null && fl.Recording) fl.RecMouse(msg, x, y, time);
            if (msg == 0x20B || msg == 0x20C)
            {
                int b = (data >> 16) & 0xFFFF;
                OnKeyOnly(b == 1 ? (int)Keys.XButton1 : (int)Keys.XButton2, msg == 0x20B);
            }
            else if (msg == Native.WM_MBUTTONDOWN || msg == Native.WM_MBUTTONUP)
                OnKeyOnly((int)Keys.MButton, msg == Native.WM_MBUTTONDOWN);
        }

        void OnKey(int vk, bool down, int time)
        {
            if (eng.Rec.On) eng.Rec.Key(vk, down, time);
            OnKeyOnly(vk, down);
        }

        void OnKeyOnly(int vk, bool down)
        {
            bool repeat = false;
            if (down) repeat = !downKeys.Add(vk); else downKeys.Remove(vk);
            if (KeyBox.Capturing && ActiveForm != null) return;

            if (down)
            {
                if (repeat) return;
                if (pickCb != null)
                {
                    if (vk == S.PickVk) { Later(() => FinishPick(true)); return; }
                    if (vk == (int)Keys.Escape) { Later(() => FinishPick(false)); return; }
                }
                if (vk == S.StopVk) { eng.StopAll(); Later(() => { Note("■ 전부 멈췄어요", true); if (eng.Rec.On) ToggleRecord(false); }); return; }
                if (vk == S.RecVk) { Later(() => ToggleRecord(false)); return; }
                if (vk == S.PickVk) { Later(ToolPick); return; }
                if (vk == S.BarVk) { Later(() => fl.ToggleRun()); return; }
                if (vk == S.ClickVk) { if (S.AcHold) eng.Clicker.Start(); else eng.Clicker.Toggle(); return; }
                if (eng.Rec.On) return;
                foreach (var m in st.Macros.ToArray())
                {
                    if (!m.Enabled || m.Vk != vk || !ModsOk(m.Ctrl, m.Shift, m.Alt)) continue;
                    if (m.KeyMode == 0) eng.Toggle(m);
                    else if (m.KeyMode == 1) eng.Start(m);
                    else eng.Restart(m);
                }
            }
            else
            {
                if (vk == S.ClickVk && S.AcHold) eng.Clicker.Stop();
                foreach (var m in st.Macros.ToArray())
                    if (m.KeyMode == 1 && m.Vk == vk) eng.Stop(m);
            }
        }

        public void Later(Action a) { try { BeginInvoke(a); } catch { } }

        void StopAll()
        {
            eng.StopAll();
            Note("■ 전부 멈췄어요", true);
        }

        // ===================== 좌표 따기 =====================
        public void PickPoint(Form dlg, Action<Point, Color> cb)
        {
            pickCb = cb; pickDlg = dlg;
            pickState = WindowState;
            // 숨긴 설정창이 Esc·Enter를 받아 혼자 닫히지 않게 잠깐 막아 둠
            if (dlg != null && !dlg.IsDisposed) { dlg.Enabled = false; dlg.Opacity = 0; }
            WindowState = FormWindowState.Minimized;
            hud.Show("🎯 원하는 곳에 마우스를 올리고 " + KeyName.Base(S.PickVk) + "  (취소 Esc)", Th.Info);
        }

        void FinishPick(bool ok)
        {
            var cb = pickCb; var dlg = pickDlg;
            pickCb = null; pickDlg = null;
            var p = Native.Cursor(); var c = Native.PixelAt(p.X, p.Y);
            hud.Hide();
            Show();
            WindowState = pickState == FormWindowState.Minimized ? FormWindowState.Normal : pickState;
            bool alive = dlg != null && !dlg.IsDisposed;
            if (alive) { dlg.Enabled = true; dlg.Opacity = 1; dlg.Activate(); } else Activate();
            if (ok && cb != null && (dlg == null || alive)) { try { cb(p, c); } catch (ObjectDisposedException) { } }
        }

        // ===================== 상태 갱신 =====================
        void UpdateRunState()
        {
            var running = eng.Running();
            int n = 0; foreach (var r in running) if (r.Alive) n++;
            foreach (DataGridViewRow r in mGrid.Rows)
            {
                var m = r.Tag as Macro;
                if (m != null) r.Cells[4].Value = eng.IsRunning(m) ? "▶ 실행 중" : "대기";
            }
            if (runBtn != null && Sel != null)
            {
                bool on = eng.IsRunning(Sel);
                runBtn.Text = on ? "■ 정지" : "▶ 실행";
                runBtn.SetColor(on ? Th.Bad : Th.Good);
            }
            if (n == 0) { shownStep = -1; aGrid.Invalidate(); }
            UpdateClickerUi();
        }

        void Tick()
        {
            SyncAwake();
            var running = eng.Running();
            var names = new List<string>();
            Runner first = null;
            foreach (var r in running) if (r.Alive) { names.Add(r.M.Name); if (first == null) first = r; }
            bool clk = eng.Clicker.On;
            bool tg = eng.Targets.On;

            if (eng.Rec.On) { pill.Text = "● 녹화 중"; pill.BackColor = Th.Panel2; }
            else if (names.Count > 0) { pill.Text = "▶ 실행 중 " + names.Count + "개"; pill.BackColor = Th.Panel2; }
            else if (fl.Recording) { pill.Text = "● 과녁 녹화 중"; pill.BackColor = Th.Panel2; }
            else if (tg) { pill.Text = "◉ 과녁 실행 중"; pill.BackColor = Th.Panel2; }
            else if (clk) { pill.Text = "⚡ 연타 중"; pill.BackColor = Th.Panel2; }
            else { pill.Text = "● 대기 중"; pill.BackColor = Th.Panel2; }

            if (S.Hud && pickCb == null && !eng.Rec.On)
            {
                if (names.Count > 0) hud.Show("▶ " + string.Join(", ", names) + (first != null ? "   " + first.Now : "") + "   (정지 " + KeyName.Base(S.StopVk) + ")", Th.Good);
                else if (tg) hud.Hide();   // 실행 중 상태는 막대 자리의 상태 카드에 표시
                else if (clk) hud.Show("⚡ 연타 중 " + eng.Clicker.Done + "회   (" + KeyName.Base(S.ClickVk) + " 끄기)", Th.Warn);
                else if ((DateTime.Now - noteTime).TotalSeconds < 2.5 && lastNote != "") hud.Show(lastNote, Th.Info);
                else if (hud.Visible) hud.Hide();
            }
            else if (!S.Hud && pickCb == null && !eng.Rec.On && hud.Visible) hud.Hide();

            // 실행 중인 줄 표시
            int idx = (Sel != null && stepMacro == Sel && eng.IsRunning(Sel)) ? stepIdx : -1;
            if (idx != shownStep)
            {
                int old = shownStep; shownStep = idx;
                if (old >= 0 && old < aGrid.Rows.Count) aGrid.InvalidateRow(old);
                if (idx >= 0 && idx < aGrid.Rows.Count)
                {
                    aGrid.InvalidateRow(idx);
                    try { if (idx < aGrid.FirstDisplayedScrollingRowIndex || idx >= aGrid.FirstDisplayedScrollingRowIndex + aGrid.DisplayedRowCount(false)) aGrid.FirstDisplayedScrollingRowIndex = Math.Max(0, idx - 2); } catch { }
                }
            }
            if (curPage == "도구") ToolTick();
            if (curPage == "연타") UpdateClickerUi();
            if (curPage == "막대" && (tg || barWasRunning)) barPage.Refresh();
            barWasRunning = tg;
        }

        bool barWasRunning;
        void Note(string s, bool hudToo)
        {
            status.Text = DateTime.Now.ToString("HH:mm:ss") + "  " + s;
            if (hudToo) { lastNote = s; noteTime = DateTime.Now; }
        }

        static List<string> Titles()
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

        // ===================== 연타 페이지 =====================
        Label acState, acCount, acCps; Btn acBtn;
        void BuildClickerPage()
        {
            var page = Page("연타");
            var wrap = new Panel { Dock = DockStyle.Fill, AutoScroll = true, BackColor = Th.Bg };
            page.Controls.Add(wrap);
            var card = new Card("연타 (오토 클릭 · 키 연타)") { Width = Th.P(620), Height = Th.P(560), Location = new Point(0, 0) };
            wrap.Controls.Add(card);
            var t = Form2();
            var kind = Th.Combo(new[] { "마우스 클릭", "키보드 키" }, S.AcKind, 160);
            var btn = Th.Combo(new[] { "왼쪽", "오른쪽", "가운데" }, S.AcBtn, 100);
            var key = new KeyBox(S.AcVk, 150) { AllowMods = false };
            kind.SelectedIndexChanged += (s, e) => { S.AcKind = kind.SelectedIndex; btn.Visible = S.AcKind == 0; key.Visible = S.AcKind == 1; Dirty(); };
            btn.SelectedIndexChanged += (s, e) => { S.AcBtn = btn.SelectedIndex; Dirty(); };
            key.Changed += (s, e) => { S.AcVk = key.Vk; Dirty(); };
            btn.Visible = S.AcKind == 0; key.Visible = S.AcKind == 1;
            AddRow(t, "무엇을", kind, btn, key);
            var iv = new NumBox(S.AcInterval, 1, 600000, 10, 140);
            iv.Changed += (s, e) => { S.AcInterval = iv.Value; Dirty(); UpdateClickerUi(); };
            acCps = Th.L("", Th.FS, Th.Sub);
            AddRow(t, "간격", iv, Th.L("ms", Th.FS, Th.Sub), acCps);
            var rd = new NumBox(S.AcRand, 0, 60000, 10, 140);
            rd.Changed += (s, e) => { S.AcRand = rd.Value; Dirty(); };
            AddRow(t, "랜덤 추가", rd, Th.L("ms (사람처럼 들쭉날쭉)", Th.FS, Th.Sub));
            var cnt = new NumBox(S.AcCount, 0, 100000000, 10, 140);
            cnt.Changed += (s, e) => { S.AcCount = cnt.Value; Dirty(); };
            AddRow(t, "횟수", cnt, Th.L("0 = 끌 때까지", Th.FS, Th.Sub));
            var fx = new Switch(S.AcFixed);
            var nx = new NumBox(S.AcX, 0, 99999, 1, 100); var ny = new NumBox(S.AcY, 0, 99999, 1, 100);
            var pk = new Btn("🎯 F8로 따기", Th.Accent);
            fx.Changed += (s, e) => { S.AcFixed = fx.On; Dirty(); };
            nx.Changed += (s, e) => { S.AcX = nx.Value; Dirty(); };
            ny.Changed += (s, e) => { S.AcY = ny.Value; Dirty(); };
            pk.Click += (s, e) => PickPoint(null, (p, c) => { nx.Value = p.X; ny.Value = p.Y; fx.On = true; });
            AddRow(t, "정해진 위치", fx, Th.L("X", Th.FB), nx, Th.L("Y", Th.FB), ny, pk);
            var hk = new KeyBox(S.ClickVk, 140) { AllowMods = false };
            hk.Changed += (s, e) => { if (hk.Vk != 0) { S.ClickVk = hk.Vk; Dirty(); acBtn.Text = AcBtnText(); } };
            var hold = new Switch(S.AcHold);
            hold.Changed += (s, e) => { S.AcHold = hold.On; Dirty(); };
            AddRow(t, "켜고 끄는 키", hk, Th.L("누르는 동안만", Th.FS, Th.Sub), hold);
            acBtn = new Btn(AcBtnText(), Th.Good, 260) { Height = Th.P(52), Font = new Font(Th.FB.FontFamily, 12f, FontStyle.Bold) };
            acBtn.Click += (s, e) => { eng.Clicker.Toggle(); UpdateClickerUi(); };
            acState = Th.L("꺼짐", new Font(Th.FB.FontFamily, 12f, FontStyle.Bold), Th.Sub);
            acCount = Th.L("", Th.F, Th.Sub);
            AddRow(t, "", acBtn, acState);
            AddRow(t, "", acCount);
            card.Controls.Add(t);
            var tip = Th.L("팁: 화면 버튼으로 켜면 이 창 위에서 바로 클릭돼요. 보통은 「켜고 끄는 키」를 게임·프로그램 위에서 누르세요.", Th.FS, Th.Sub);
            tip.MaximumSize = new Size(Th.P(580), 0);
            AddRow(t, "", tip);
            UpdateClickerUi();
        }
        string AcBtnText() { return eng.Clicker.On ? "■ 연타 끄기 (" + KeyName.Base(S.ClickVk) + ")" : "⚡ 연타 켜기 (" + KeyName.Base(S.ClickVk) + ")"; }
        void UpdateClickerUi()
        {
            if (acBtn == null) return;
            bool on = eng.Clicker.On;
            acBtn.Text = AcBtnText(); acBtn.SetColor(on ? Th.Bad : Th.Good);
            acState.Text = on ? "● 켜짐" : "꺼짐"; acState.ForeColor = on ? Th.Good : Th.Sub;
            acCount.Text = on || eng.Clicker.Done > 0 ? "누른 횟수: " + eng.Clicker.Done.ToString("N0") : "";
            acCps.Text = "≈ 1초에 " + (1000.0 / Math.Max(1, S.AcInterval + 12)).ToString("0.#") + "번";
        }

        // ===================== 도구 페이지 =====================
        Label tPos, tHex, tRgb, tWin; Swatch tSw; PictureBox tZoom; ListBox tHist, tWins, tImgs;
        void BuildToolsPage()
        {
            var page = Page("도구");
            var grid = new TableLayoutPanel { Dock = DockStyle.Fill, ColumnCount = 2, RowCount = 2, BackColor = Th.Bg };
            grid.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 50)); grid.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 50));
            grid.RowStyles.Add(new RowStyle(SizeType.Percent, 55)); grid.RowStyles.Add(new RowStyle(SizeType.Percent, 45));
            page.Controls.Add(grid);

            var c1 = new Card("마우스 위치 · 색 (실시간)") { Dock = DockStyle.Fill, Margin = new Padding(0, 0, Th.P(6), Th.P(6)) };
            tZoom = new PictureBox { Size = new Size(Th.P(150), Th.P(150)), Dock = DockStyle.Right, BackColor = Th.Panel2 };
            var info = new Flow(true) { Dock = DockStyle.Fill, AutoSize = false };
            tPos = Th.L("X 0   Y 0", new Font(Th.FB.FontFamily, 16f, FontStyle.Bold), Th.Text);
            tSw = new Swatch(60) { Height = Th.P(30) };
            tHex = Th.L("#000000", new Font("Consolas", 14f, FontStyle.Bold), Th.Text);
            tRgb = Th.L("RGB 0, 0, 0", Th.F, Th.Sub);
            tWin = Th.L("", Th.FS, Th.Sub); tWin.MaximumSize = new Size(Th.P(300), 0);
            var tipL = Th.L(KeyName.Base(S.PickVk) + " 누르면 지금 위치·색이 아래 목록에 저장되고 복사돼요", Th.FS, Th.Info);
            tipL.MaximumSize = new Size(Th.P(300), 0);
            info.Add(tPos, new Flow().Add(tSw, tHex), tRgb, tWin, tipL);
            c1.Controls.Add(info); c1.Controls.Add(tZoom);
            grid.Controls.Add(c1, 0, 0);

            var c2 = new Card("따 놓은 좌표 · 색") { Dock = DockStyle.Fill, Margin = new Padding(Th.P(6), 0, 0, Th.P(6)) };
            tHist = MkList();
            var hb = new Flow { Dock = DockStyle.Bottom };
            var cp = new Btn("복사", Th.Line); cp.Click += (s, e) => { if (tHist.SelectedItem != null) try { Clipboard.SetText(tHist.SelectedItem.ToString()); } catch { } };
            var cl = new Btn("비우기", Th.Line); cl.Click += (s, e) => tHist.Items.Clear();
            hb.Add(cp, cl);
            c2.Controls.Add(tHist); c2.Controls.Add(hb);
            grid.Controls.Add(c2, 1, 0);

            var c3 = new Card("찾기용 이미지 만들기") { Dock = DockStyle.Fill, Margin = new Padding(0, Th.P(6), Th.P(6), 0) };
            tImgs = MkList();
            var ib = new Flow { Dock = DockStyle.Bottom };
            var cut = new Btn("✂ 화면 잘라서 저장", Th.Accent);
            cut.Click += (s, e) =>
            {
                Rectangle r; Bitmap bm;
                if (CaptureForm.Pick(this, "저장할 부분을 드래그하세요", out r, out bm))
                {
                    string f = Path.Combine(Store.ImageDir, "img_" + DateTime.Now.ToString("yyyyMMdd_HHmmss") + ".png");
                    bm.Save(f, System.Drawing.Imaging.ImageFormat.Png); bm.Dispose();
                    LoadImgs(); Note("이미지 저장: " + Path.GetFileName(f) + " (" + r.Width + "x" + r.Height + ")", true);
                }
            };
            var of = new Btn("📁 폴더 열기", Th.Line); of.Click += (s, e) => { try { Process.Start(Store.ImageDir); } catch { } };
            var rf = new Btn("새로고침", Th.Line); rf.Click += (s, e) => LoadImgs();
            ib.Add(cut, of, rf);
            c3.Controls.Add(tImgs); c3.Controls.Add(ib);
            grid.Controls.Add(c3, 0, 1);
            LoadImgs();

            var c4 = new Card("열려 있는 창 제목") { Dock = DockStyle.Fill, Margin = new Padding(Th.P(6), Th.P(6), 0, 0) };
            tWins = MkList();
            var wb = new Flow { Dock = DockStyle.Bottom };
            var wr = new Btn("새로고침", Th.Line); wr.Click += (s, e) => { tWins.Items.Clear(); foreach (var w in Titles()) tWins.Items.Add(w); };
            var wc = new Btn("복사", Th.Line); wc.Click += (s, e) => { if (tWins.SelectedItem != null) try { Clipboard.SetText(tWins.SelectedItem.ToString()); } catch { } };
            wb.Add(wr, wc);
            c4.Controls.Add(tWins); c4.Controls.Add(wb);
            grid.Controls.Add(c4, 1, 1);
        }

        ListBox MkList()
        {
            return new ListBox { Dock = DockStyle.Fill, BackColor = Th.Panel2, ForeColor = Th.Text, BorderStyle = BorderStyle.None, Font = Th.FM, IntegralHeight = false, ItemHeight = Th.P(20) };
        }

        void LoadImgs()
        {
            tImgs.Items.Clear();
            try { foreach (var f in Directory.GetFiles(Store.ImageDir, "*.png")) tImgs.Items.Add(Path.GetFileName(f)); } catch { }
        }

        void ToolTick()
        {
            var p = Native.Cursor();
            var c = Native.PixelAt(p.X, p.Y);
            tPos.Text = "X " + p.X + "   Y " + p.Y;
            tSw.C = c; tSw.Invalidate();
            tHex.Text = "#" + (c.ToArgb() & 0xFFFFFF).ToString("X6");
            tRgb.Text = "RGB " + c.R + ", " + c.G + ", " + c.B;
            tWin.Text = "지금 창: " + Native.ForegroundTitle();
            try
            {
                int n = 15;
                using (var b = Finder.Capture(new Rectangle(p.X - n / 2, p.Y - n / 2, n, n)))
                {
                    var z = new Bitmap(tZoom.Width, tZoom.Height);
                    using (var g = Graphics.FromImage(z))
                    {
                        g.InterpolationMode = InterpolationMode.NearestNeighbor;
                        g.PixelOffsetMode = PixelOffsetMode.Half;
                        g.DrawImage(b, new Rectangle(0, 0, z.Width, z.Height));
                        float cw = z.Width / (float)n;
                        using (var pen = new Pen(Color.Red, 2)) g.DrawRectangle(pen, cw * (n / 2), cw * (n / 2), cw, cw);
                    }
                    var old = tZoom.Image; tZoom.Image = z; if (old != null) old.Dispose();
                }
            }
            catch { }
        }

        void ToolPick()
        {
            var p = Native.Cursor(); var c = Native.PixelAt(p.X, p.Y);
            string s = p.X + ", " + p.Y + "   #" + (c.ToArgb() & 0xFFFFFF).ToString("X6");
            if (tHist != null) { tHist.Items.Insert(0, s); }
            try { Clipboard.SetText(s); } catch { }
            // 설정창이 열려 있거나 녹화 중이면 좌표만 복사
            bool busy = eng.Rec.On || fl.Recording;
            foreach (Form f in Application.OpenForms) if (f.Modal || f is CaptureForm) busy = true;
            if (S.PickDo == 1 && !busy)
            {
                if (eng.Targets.On) { Note("🎯 " + s + " 복사했어요 (과녁 실행 중이라 과녁은 안 놓았어요)", true); return; }
                int n = fl.AddAt(p);
                Note("🎯 (" + p.X + ", " + p.Y + ")에 " + n + "번 과녁을 놓았어요", true);
                return;
            }
            if (S.PickDo == 2 && !busy)
            {
                if (Sel == null) { Note("🎯 " + s + " 복사했어요 (클릭을 넣을 매크로를 먼저 고르세요)", true); return; }
                if (eng.IsRunning(Sel)) { Note("🎯 " + s + " 복사했어요 (매크로 실행 중이라 안 넣었어요)", true); return; }
                InsertAct(new Act { Type = T.Click, X = p.X, Y = p.Y, Ms = 100 }, false);
                Note("🎯 「" + Sel.Name + "」에 (" + p.X + ", " + p.Y + ") 클릭을 넣었어요", true);
                return;
            }
            Note("🎯 " + s + " 복사했어요", true);
        }

        // ===================== 설정 페이지 =====================
        void BuildSettingsPage()
        {
            var page = Page("설정");
            var wrap = new FlowLayoutPanel { Dock = DockStyle.Fill, AutoScroll = true, BackColor = Th.Bg, FlowDirection = FlowDirection.LeftToRight };
            page.Controls.Add(wrap);

            Func<string, int, Card> mk = (title, h) => new Card(title) { Width = Th.P(470), Height = Th.P(h), Margin = new Padding(0, 0, Th.P(12), Th.P(12)) };

            var c1 = mk("단축키", 340);
            var t1 = Form2();
            Func<int, Action<int>, KeyBox> kb = (v, set) => { var k = new KeyBox(v, 150) { AllowMods = false }; k.Changed += (s, e) => { if (k.Vk != 0) { set(k.Vk); Dirty(); Note("단축키를 바꿨어요. 화면 글자는 다시 켜면 바뀌어요.", false); } }; return k; };
            AddRow(t1, "전체 정지", kb(S.StopVk, v => S.StopVk = v));
            AddRow(t1, "녹화 시작/끝", kb(S.RecVk, v => S.RecVk = v));
            AddRow(t1, "좌표·색 따기", kb(S.PickVk, v => S.PickVk = v));
            AddRow(t1, "연타 켜기/끄기", kb(S.ClickVk, v => S.ClickVk = v));
            AddRow(t1, "과녁 시작/정지", kb(S.BarVk, v => S.BarVk = v));
            var pd = Th.Combo(new[] { "좌표·색만 복사", "그 자리에 과녁 놓기", "선택한 매크로에 클릭 넣기" }, Math.Max(0, Math.Min(2, S.PickDo)), 210);
            pd.SelectedIndexChanged += (s, e) => { S.PickDo = pd.SelectedIndex; Dirty(); };
            AddRow(t1, KeyName.Base(S.PickVk) + " 따로 누르면", pd);
            var pdl = Th.L("동작 설정창의 「" + KeyName.Base(S.PickVk) + "로 따기」는 그대로예요. 언제든 좌표·색은 복사돼요.", Th.FS, Th.Sub);
            pdl.MaximumSize = new Size(Th.P(320), 0);
            AddRow(t1, "", pdl);
            c1.Controls.Add(t1);

            var c2 = mk("입력 방식", 230);
            var t2 = Form2();
            var sc = new Switch(S.ScanCode); sc.Changed += (s, e) => { S.ScanCode = Input.ScanMode = sc.On; Dirty(); };
            AddRow(t2, "게임 호환 모드", sc, Th.L("키를 하드웨어 신호처럼 보냄", Th.FS, Th.Sub));
            var adminL = Th.L(IsAdmin() ? "✔ 관리자 권한으로 실행 중" : "관리자 권한 아님", Th.FS, IsAdmin() ? Th.Good : Th.Warn);
            var adm = new Btn("🛡 관리자 권한으로 다시 켜기", Th.Line);
            adm.Click += (s, e) =>
            {
                try { st.Save(); Process.Start(new ProcessStartInfo(Application.ExecutablePath) { Verb = "runas", UseShellExecute = true }); tray.Visible = false; Environment.Exit(0); }
                catch { Note("취소됐어요", false); }
            };
            AddRow(t2, "권한", adminL);
            AddRow(t2, "", adm);
            var an = Th.L("게임이 관리자 권한으로 돌아가면 이 프로그램도 관리자로 켜야 키가 들어가요.", Th.FS, Th.Sub);
            an.MaximumSize = new Size(Th.P(320), 0);
            AddRow(t2, "", an);
            c2.Controls.Add(t2);

            var c3 = mk("녹화", 190);
            var t3 = Form2();
            var rm = new Switch(S.RecMove); rm.Changed += (s, e) => { S.RecMove = rm.On; Dirty(); };
            AddRow(t3, "마우스 이동도 기록", rm, Th.L("끄면 클릭한 위치만", Th.FS, Th.Sub));
            var rdl = new Switch(S.RecDelay); rdl.Changed += (s, e) => { S.RecDelay = rdl.On; Dirty(); };
            AddRow(t3, "실제 시간 간격 기록", rdl);
            var fd = new NumBox(S.RecFixedDelay, 0, 10000, 10, 120); fd.Changed += (s, e) => { S.RecFixedDelay = fd.Value; Dirty(); };
            AddRow(t3, "고정 간격", fd, Th.L("ms (위 스위치 끌 때)", Th.FS, Th.Sub));
            c3.Controls.Add(t3);

            var c4 = mk("화면", 320);
            var t4 = Form2();
            var tp = new Switch(S.TopMost); tp.Changed += (s, e) => { S.TopMost = TopMost = tp.On; Dirty(); };
            AddRow(t4, "항상 위에", tp);
            var hu = new Switch(S.Hud); hu.Changed += (s, e) => { S.Hud = hu.On; Dirty(); };
            AddRow(t4, "실행 알림 띄우기", hu, Th.L("화면 오른쪽 위 작은 알림", Th.FS, Th.Sub));
            var tr = new Switch(S.Tray); tr.Changed += (s, e) => { S.Tray = tr.On; Dirty(); };
            AddRow(t4, "최소화하면 트레이로", tr);
            var kw = new Switch(S.KeepAwake); kw.Changed += (s, e) => { S.KeepAwake = kw.On; Dirty(); };
            AddRow(t4, "실행 중 화면 켜 두기", kw, Th.L("매크로·과녁·녹화 중엔 화면 꺼짐·절전 안 함", Th.FS, Th.Sub));
            var ne = Th.Combo(new[] { "끔", "조건·문제로 멈출 때", "끝날 때도 알림" }, Math.Max(0, Math.Min(2, S.NotifyEnd)), 170);
            ne.SelectedIndexChanged += (s, e) => { S.NotifyEnd = ne.SelectedIndex; Dirty(); };
            AddRow(t4, "멈추면 알림", ne, Th.L("소리 + 윈도우 알림", Th.FS, Th.Sub));
            var ac = Th.Combo(Th.ThemeNames, S.Theme, 140);
            var ap = new Btn("적용 (다시 켜기)", Th.Line);
            ac.SelectedIndexChanged += (s, e) => { S.Theme = ac.SelectedIndex; Dirty(); };
            ap.Click += (s, e) => { st.Save(); tray.Visible = false; Application.Restart(); Environment.Exit(0); };
            AddRow(t4, "테마", ac, ap);
            c4.Controls.Add(t4);

            var c5 = mk("파일", 150);
            var t5 = Form2();
            var fl = Th.L(Store.FilePath, Th.FS, Th.Sub); fl.MaximumSize = new Size(Th.P(320), 0);
            AddRow(t5, "저장 위치", fl);
            var ob = new Btn("📁 폴더 열기", Th.Line); ob.Click += (s, e) => { try { Process.Start(Store.Dir); } catch { } };
            var sv = new Btn("지금 저장", Th.Line); sv.Click += (s, e) => { st.Save(); Note("저장했어요", false); };
            AddRow(t5, "", ob, sv);
            c5.Controls.Add(t5);

            var c6 = mk("업데이트", 190);
            var t6 = Form2();
            AddRow(t6, "지금 버전", Th.L(Updater.Current, Th.FB, Th.Text));
            var ck = new Btn("업데이트 확인", Th.Accent); ck.Click += (s, e) => Updater.Check(this, true);
            var gh = new Btn("다운로드 페이지", Th.Panel2); gh.Click += (s, e) => { try { Process.Start(Updater.Page); } catch { } };
            AddRow(t6, "", ck, gh);
            var au = new Switch(S.AutoUpdate); au.Changed += (s, e) => { S.AutoUpdate = au.On; Dirty(); };
            AddRow(t6, "자동 확인", au, Th.L("켤 때 하루 한 번", Th.FS, Th.Sub));
            c6.Controls.Add(t6);
            wrap.Controls.AddRange(new Control[] { c1, c2, c3, c4, c5, c6 });
        }

        static bool IsAdmin()
        {
            try { return new System.Security.Principal.WindowsPrincipal(System.Security.Principal.WindowsIdentity.GetCurrent()).IsInRole(System.Security.Principal.WindowsBuiltInRole.Administrator); }
            catch { return false; }
        }

        // ===================== 도움말 =====================
        void BuildHelpPage()
        {
            var page = Page("도움말");
            var card = new Card("사용법") { Dock = DockStyle.Fill };
            var rt = new RichTextBox { Dock = DockStyle.Fill, BackColor = Th.Panel, ForeColor = Th.Text, BorderStyle = BorderStyle.None, ReadOnly = true, Font = new Font("Malgun Gothic", 10.5f) };
            string stop = KeyName.Base(S.StopVk), rec = KeyName.Base(S.RecVk), pick = KeyName.Base(S.PickVk), ck = KeyName.Base(S.ClickVk);
            rt.Text =
"■ 도구 막대로 클릭 매크로 (폰 버전과 같은 방식)\n" +
"  1. 화면에 뜬 막대에서 ◉를 누르면 번호 과녁이 생겨요. 끌어서 누를 곳에 놓으세요.\n" +
"  2. ▶ 또는 " + KeyName.Base(S.BarVk) + "를 누르면 1번부터 차례대로 눌러요. 다시 누르면 멈춰요.\n" +
"  3. 과녁 두 번 클릭: 설정(더블클릭·길게·오른쪽 버튼·횟수·대기) · 오른쪽 클릭: 복제·건너뛰기·순서·삭제\n" +
"  4. 막대 버튼: ◉ 과녁(오른쪽 클릭: 종류) · 스와이프 · − 마지막 지우기 · 녹화 · 저장 · 불러오기 · 설정 · 숨기기\n" +
"     ⌄ 접기: 전체 → 주요 기능 → 시작만 (▶ 길게 누르거나 오른쪽 클릭하면 다시 펼침)\n" +
"  5. 녹화: 평소처럼 클릭·드래그하면 과녁이 돼요. 「완료」로 끝, 되돌리기·일시정지·표시·취소도 있어요.\n\n" +
"■ 빠르게 시작하기 (키보드 매크로)\n" +
"  1. [매크로] 탭에서 「+ 새 매크로」를 누르세요.\n" +
"  2. 「시작 키」 칸을 누르고 원하는 키(예: F2)를 누르세요.\n" +
"  3. 「+ 동작 추가」로 키 입력·클릭·대기 등을 넣거나, 「● 녹화」로 직접 해 보이세요.\n" +
"  4. 게임·프로그램으로 가서 시작 키를 누르면 실행돼요. 멈출 때는 다시 누르거나 " + stop + ".\n\n" +
"■ 기본 단축키 (설정에서 바꿀 수 있어요)\n" +
"  " + stop + "  전체 정지 (언제든 모든 매크로·연타를 멈춤)\n" +
"  " + rec + "  녹화 시작 / 끝\n" +
"  " + pick + "  좌표·색 따기 (따로 누르면 [설정]에서 고른 대로: 그 자리에 과녁 놓기 / 선택한 매크로에 클릭 넣기)\n" +
"  " + ck + "  연타 켜기 / 끄기\n\n" +
"■ 동작 종류\n" +
"  키보드: 키 입력(조합키, 꾹 누르기), 글자 입력(한글 가능, 붙여넣기), 백그라운드 키\n" +
"  마우스: 클릭(더블·꾹), 이동(부드럽게), 드래그, 휠, 백그라운드 클릭\n" +
"  대기·조건: 대기(랜덤 시간), 색 찾기, 이미지 찾기, 글자 찾기(화면 글자 읽기), 창 찾기\n" +
"  흐름: 반복 시작/끝(겹쳐 쓰기 가능), 라벨, 라벨로 이동, 다른 매크로 실행, 정지\n" +
"  기타: 프로그램 실행, 소리·알림, 메모\n\n" +
"■ 조건 쓰는 법 (예: 버튼이 보이면 누르고, 없으면 기다리기)\n" +
"  1. 「이미지 찾기」에서 「✂ 화면에서 자르기」로 버튼 그림을 저장\n" +
"  2. 「찾으면 클릭」 켜기, 「기다리는 시간」 5000ms\n" +
"  3. 「못 찾았을 때 → 라벨로 이동」으로 처음으로 돌아가게 하면 될 때까지 반복해요.\n" +
"  · 「찾은 횟수」 10 + 「매크로 정지」: 10번째 찾으면 멈춤 · 「못 찾은 횟수」 3: 3번 연속 못 찾을 때만 그 동작\n" +
"  · 「글자 찾기」: 「보상 받기」처럼 화면에 보이는 글자를 찾아요. 「지금 화면 읽어보기」로 미리 시험해 보세요.\n" +
"  · 「🔍 지금 화면에서 찾기 시험」: 그림이 지금 화면에서 몇 % 맞는지, 어디를 찾는지 보여 줘요. 못 찾으면 몇 %로 낮추면 되는지도 알려 줘요.\n" +
"  · 그림을 여러 장 넣으면 그중 하나라도 보일 때 찾은 걸로 해요 (앞 그림부터).\n\n" +
"■ 실행 기록\n" +
"  [기록] 탭에서 언제 몇 바퀴 돌았는지, 어디서 왜 멈췄는지 봐요. 조건 때문에 멈추면 그 순간 화면 사진도 남아요.\n" +
"  [설정]의 「멈추면 알림」을 켜 두면 조건이나 문제로 멈출 때 소리와 윈도우 알림으로 알려 줘요. 알림을 누르면 [기록]이 열려요.\n\n" +
"■ 키 방식\n" +
"  누르면 시작/다시 누르면 정지 · 누르고 있는 동안만 · 누를 때마다 처음부터\n" +
"  시작 키로 마우스 휠버튼·옆버튼(앞으로/뒤로)도 쓸 수 있어요.\n\n" +
"■ 자동 시작\n" +
"  매크로 설정에서 「자동 시작」을 고르고 위쪽 「자동 시작 감시」를 켜면,\n" +
"  정해진 시각 / 특정 위치에 색이 보일 때 / 화면에 이미지가 보일 때 저절로 시작해요.\n\n" +
"■ 알아 두기\n" +
"  · 게임이 관리자 권한이면 [설정]에서 「관리자 권한으로 다시 켜기」를 누르세요.\n" +
"  · 온라인 게임은 매크로를 막거나 계정 제재 사유로 보는 경우가 많아요. 혼자 하는 게임이나 반복 작업에 쓰세요.\n" +
"  · 매크로는 프로그램 옆 macros.json에 자동 저장돼요. [파일 ▾]로 백업·공유할 수 있어요.\n";
            card.Controls.Add(rt);
            page.Controls.Add(card);
        }
    }
}
